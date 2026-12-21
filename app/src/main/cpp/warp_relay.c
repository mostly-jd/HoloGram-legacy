#include <jni.h>
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

#include "warp_stack.h"

#define MAX_CLIENTS 8
#define SOCKS_USER "hologram"

static atomic_int running;
static int listener = -1, udp = -1, accept_started, udp_started;
static pthread_t accept_thread, udp_thread;
static pthread_mutex_t clients_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t clients_drained = PTHREAD_COND_INITIALIZER;
static int slots[MAX_CLIENTS], clients;
static char socks_secret[33];

static int nonblocking(int fd) {
    int flags = fcntl(fd, F_GETFL, 0);
    return flags >= 0 && fcntl(fd, F_SETFL, flags | O_NONBLOCK) == 0;
}

static int read_exact(int fd, void *data, size_t size) {
    uint8_t *out = data;
    while (size) {
        ssize_t used = recv(fd, out, size, 0);
        if (used < 0 && errno == EINTR) continue;
        if (used <= 0) return 0;
        out += used;
        size -= (size_t)used;
    }
    return 1;
}

static int write_exact(int fd, const void *data, size_t size) {
    const uint8_t *in = data;
    while (size) {
        ssize_t used = send(fd, in, size, MSG_NOSIGNAL);
        if (used < 0 && errno == EINTR) continue;
        if (used <= 0) return 0;
        in += used;
        size -= (size_t)used;
    }
    return 1;
}

static int authenticate(int fd) {
    uint8_t hdr[2], data[255];
    if (!read_exact(fd, hdr, 2) || hdr[0] != 5 || hdr[1] == 0 || !read_exact(fd, data, hdr[1])) return 0;
    int supported = 0;
    for (unsigned i = 0; i < hdr[1]; ++i) supported |= data[i] == 2;
    const uint8_t method[2] = {5, (uint8_t)(supported ? 2 : 255)};
    if (!write_exact(fd, method, 2) || !supported) return 0;
    if (!read_exact(fd, hdr, 2) || hdr[0] != 1 || !read_exact(fd, data, hdr[1])) return 0;
    int valid = hdr[1] == strlen(SOCKS_USER) && memcmp(data, SOCKS_USER, hdr[1]) == 0;
    uint8_t length;
    if (!read_exact(fd, &length, 1) || !read_exact(fd, data, length)) return 0;
    unsigned difference = length ^ 32;
    if (length == 32) for (unsigned i = 0; i < 32; ++i) difference |= data[i] ^ (uint8_t)socks_secret[i];
    valid &= difference == 0;
    const uint8_t reply[2] = {1, (uint8_t)(valid ? 0 : 1)};
    return write_exact(fd, reply, 2) && valid;
}

static int socks_request(int fd, char host[256], uint16_t *port) {
    uint8_t hdr[4];
    if (!read_exact(fd, hdr, sizeof(hdr)) || hdr[0] != 5 || hdr[1] != 1 || hdr[2] != 0) return 0;
    if (hdr[3] == 1) {
        struct in_addr address;
        if (!read_exact(fd, &address, sizeof(address)) || !inet_ntop(AF_INET, &address, host, 256)) return 0;
    } else if (hdr[3] == 3) {
        uint8_t length;
        if (!read_exact(fd, &length, 1) || !length || !read_exact(fd, host, length)) return 0;
        for (unsigned i = 0; i < length; ++i) {
            unsigned char c = (unsigned char)host[i];
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.')) return 0;
        }
        host[length] = 0;
    } else return 0;
    if (!read_exact(fd, hdr, 2)) return 0;
    *port = (uint16_t)((hdr[0] << 8) | hdr[1]);
    return *port != 0;
}

struct channel { uint8_t data[8192]; int offset, size, eof, finished; };

static int local_result(ssize_t count) {
    return count < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) ? WARP_AGAIN : (int)count;
}

static int was_written(struct channel *ch, int count, int *progress) {
    if (count == WARP_AGAIN) return 1;
    if (count <= 0) return 0;
    ch->offset += count;
    if (ch->offset == ch->size) ch->offset = ch->size = 0;
    *progress = 1;
    return 1;
}

static int was_read(struct channel *ch, int count, int *progress) {
    if (count == WARP_AGAIN) return 1;
    if (count < 0) return 0;
    ch->size = count;
    ch->eof = count == 0;
    *progress = 1;
    return 1;
}

static void relay(int local, int stream) {
    struct channel out = {0}, in = {0};
    while (atomic_load(&running) && !(out.finished && in.finished)) {
        int progress = 0;
        if (out.size && !was_written(&out, warp_stream_write(stream, out.data + out.offset, out.size - out.offset), &progress)) break;
        if (in.size && !was_written(&in, local_result(send(local, in.data + in.offset, in.size - in.offset, MSG_NOSIGNAL)), &progress)) break;
        if (!out.size && !out.eof && !was_read(&out, local_result(recv(local, out.data, sizeof(out.data), 0)), &progress)) break;
        if (!in.size && !in.eof && !was_read(&in, warp_stream_read(stream, in.data, sizeof(in.data)), &progress)) break;
        if (out.eof && !out.size && !out.finished) { warp_stream_finish_write(stream); out.finished = 1; }
        if (in.eof && !in.size && !in.finished) { shutdown(local, SHUT_WR); in.finished = 1; }
        if (!progress) {
            short events = (!out.size && !out.eof ? POLLIN : 0) | (in.size ? POLLOUT : 0);
            struct pollfd waiting = {local, events, 0};
            if (!events) poll(NULL, 0, 25);
            else poll(&waiting, 1, 25);
        }
    }
}

static void release_slot(int slot) {
    pthread_mutex_lock(&clients_lock);
    close(slots[slot]);
    slots[slot] = -1;
    --clients;
    pthread_cond_broadcast(&clients_drained);
    pthread_mutex_unlock(&clients_lock);
}

static void *handle_client(void *data) {
    int slot = (int)(intptr_t)data;
    int fd = slots[slot];
    const struct timeval timeout = {8, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
    char host[256];
    uint16_t port;
    int stream = -1;
    if (authenticate(fd) && socks_request(fd, host, &port)) {
        if (atomic_load(&running) && warp_stack_ready()) stream = warp_stream_connect(host, port);
        uint8_t reply[10] = {5, (uint8_t)(stream >= 0 ? 0 : 4), 0, 1};
        if (write_exact(fd, reply, sizeof(reply)) && stream >= 0 && nonblocking(fd)) relay(fd, stream);
    }
    if (stream >= 0) warp_stream_close(stream);
    release_slot(slot);
    return NULL;
}

static void *listen_loop(void *ignored) {
    (void)ignored;
    struct pollfd waiting = {listener, POLLIN, 0};
    while (atomic_load(&running)) {
        if (poll(&waiting, 1, 200) <= 0) continue;
        int fd = accept(listener, NULL, NULL);
        if (fd < 0) continue;
        pthread_mutex_lock(&clients_lock);
        int slot = 0;
        while (slot < MAX_CLIENTS && slots[slot] >= 0) ++slot;
        if (slot < MAX_CLIENTS && atomic_load(&running)) { slots[slot] = fd; ++clients; }
        else slot = MAX_CLIENTS;
        pthread_mutex_unlock(&clients_lock);
        if (slot == MAX_CLIENTS) { close(fd); continue; }
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setstacksize(&attr, 65536);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        pthread_t thread;
        int result = pthread_create(&thread, &attr, handle_client, (void *)(intptr_t)slot);
        pthread_attr_destroy(&attr);
        if (result != 0) release_slot(slot);
    }
    return NULL;
}

static int send_underlay(const void *data, size_t size) {
    return atomic_load(&running) ? (int)send(udp, data, size, MSG_DONTWAIT | MSG_NOSIGNAL) : -1;
}

static void *udp_loop(void *ignored) {
    (void)ignored;
    struct pollfd waiting = {udp, POLLIN, 0};
    uint8_t data[1536];
    while (atomic_load(&running)) {
        if (poll(&waiting, 1, 200) <= 0) continue;
        /* An oversized UDP datagram must not be passed to the WireGuard parser truncated. */
        ssize_t got = recv(udp, data, sizeof(data), MSG_DONTWAIT | MSG_TRUNC);
        if (got > 0 && (size_t)got <= sizeof(data)) warp_stack_packet(data, (size_t)got);
    }
    return NULL;
}

static void stop_relay(void) {
    atomic_store(&running, 0);
    if (accept_started) { shutdown(listener, SHUT_RDWR); pthread_join(accept_thread, NULL); accept_started = 0; }
    pthread_mutex_lock(&clients_lock);
    if (clients) for (int i = 0; i < MAX_CLIENTS; i++) if (slots[i] >= 0) shutdown(slots[i], SHUT_RDWR);
    while (clients) pthread_cond_wait(&clients_drained, &clients_lock);
    pthread_mutex_unlock(&clients_lock);
    if (udp_started) { pthread_join(udp_thread, NULL); udp_started = 0; }
    warp_stack_stop();
    if (listener >= 0) { close(listener); listener = -1; }
    if (udp >= 0) { close(udp); udp = -1; }
    memset(socks_secret, 0, sizeof(socks_secret));
}

static int start_relay(const char *address, const char *dns, const char *remote, int port,
                       const char *private_key, const char *public_key, const uint8_t *psk,
                       const uint8_t reserved[3], uint16_t mtu, uint16_t keepalive) {
    stop_relay();
    unsigned char password[16];
    FILE *random = fopen("/dev/urandom", "rb");
    if (!random) return -1;
    size_t got = fread(password, 1, sizeof(password), random);
    fclose(random);
    if (got != sizeof(password)) return -1;
    for (size_t i = 0; i < sizeof(password); ++i) snprintf(socks_secret + 2 * i, 3, "%02x", password[i]);
    struct sockaddr_in peer = {0};
    peer.sin_family = AF_INET;
    peer.sin_port = htons((uint16_t)port);
    if (inet_pton(AF_INET, remote, &peer.sin_addr) != 1) goto fail;
    udp = socket(AF_INET, SOCK_DGRAM, 0);
    if (udp < 0 || connect(udp, (struct sockaddr *)&peer, sizeof(peer)) < 0 || !nonblocking(udp)) goto fail;
    atomic_store(&running, 1);
    if (!warp_stack_start(address, dns, remote, (uint16_t)port, private_key, public_key, psk, reserved,
            mtu, keepalive, send_underlay)) goto fail;
    if (pthread_create(&udp_thread, NULL, udp_loop, NULL)) goto fail;
    udp_started = 1;
    for (int i = 0; i < 60 && !warp_stack_ready(); ++i) {
        const struct timespec delay = {0, 100 * 1000000L};
        nanosleep(&delay, NULL);
    }
    if (!warp_stack_ready()) goto fail;

    listener = socket(AF_INET, SOCK_STREAM, 0);
    struct sockaddr_in local = {0};
    local.sin_family = AF_INET;
    local.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    socklen_t length = sizeof(local);
    if (listener < 0 || !nonblocking(listener) || bind(listener, (struct sockaddr *)&local, sizeof(local)) < 0
            || listen(listener, MAX_CLIENTS) < 0 || getsockname(listener, (struct sockaddr *)&local, &length) < 0) goto fail;
    for (int i = 0; i < MAX_CLIENTS; ++i) slots[i] = -1;
    if (pthread_create(&accept_thread, NULL, listen_loop, NULL)) goto fail;
    accept_started = 1;
    return ntohs(local.sin_port);
fail:
    stop_relay();
    return -1;
}

JNIEXPORT jobjectArray JNICALL
Java_org_hologram_messenger_net_WarpProvisioner_nativeStartRelay(JNIEnv *env, jclass ignored,
        jstring ip, jstring dns, jstring endpoint, jint port, jstring priv, jstring pub,
        jbyteArray preshared, jbyteArray reserved, jint mtu, jint keepalive) {
    (void)ignored;
    if (!ip || !dns || !endpoint || !priv || !pub || !reserved || port < 1 || port > 65535
            || mtu < 576 || mtu > 1420 || keepalive < 0 || keepalive > 65535
            || (*env)->GetArrayLength(env, reserved) != 3
            || (preshared && (*env)->GetArrayLength(env, preshared) != 32)) return NULL;
    jstring inputs[] = {ip, dns, endpoint, priv, pub};
    const char *values[5] = {NULL};
    int local = -1;
    for (size_t i = 0; i < 5; ++i) {
        values[i] = (*env)->GetStringUTFChars(env, inputs[i], NULL);
        if (!values[i]) goto release;
    }
    uint8_t psk[32], identifiers[3];
    if (preshared) (*env)->GetByteArrayRegion(env, preshared, 0, 32, (jbyte *)psk);
    (*env)->GetByteArrayRegion(env, reserved, 0, 3, (jbyte *)identifiers);
    local = start_relay(values[0], values[1], values[2], port, values[3], values[4], preshared ? psk : NULL,
                        identifiers, (uint16_t)mtu, (uint16_t)keepalive);
    for (volatile uint8_t *p = psk; p < psk + sizeof(psk); ++p) *p = 0;
release:
    for (size_t i = 0; i < 5; ++i) if (values[i]) (*env)->ReleaseStringUTFChars(env, inputs[i], values[i]);
    if (local <= 0) return NULL;
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    if (!string_class) { stop_relay(); return NULL; }
    jobjectArray result = (*env)->NewObjectArray(env, 2, string_class, NULL);
    char text[8];
    snprintf(text, sizeof(text), "%d", local);
    jstring local_port = (*env)->NewStringUTF(env, text);
    jstring password = (*env)->NewStringUTF(env, socks_secret);
    if (!result || !local_port || !password) { stop_relay(); return NULL; }
    (*env)->SetObjectArrayElement(env, result, 0, local_port);
    (*env)->SetObjectArrayElement(env, result, 1, password);
    return result;
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_net_WarpProvisioner_nativeStopRelay(JNIEnv *env, jclass ignored) {
    (void)env; (void)ignored;
    stop_relay();
}
