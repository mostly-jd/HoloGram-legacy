#include "warp_stack.h"
#include "lwip/dns.h"
#include "lwip/netdb.h"
#include "lwip/sockets.h"
#include "lwip/tcpip.h"
#include "lwip/timeouts.h"
#include "lwip/udp.h"

#include <errno.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static struct netif tunnel;
static ip_addr_t peer_address;
static uint16_t peer_port;
static uint8_t peer_index = 0xff;
static uint8_t wire_reserved[3];
static int installed;
static warp_datagram_sink underlay;

static pthread_once_t stack_once = PTHREAD_ONCE_INIT;
static pthread_mutex_t ready_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t ready_cond = PTHREAD_COND_INITIALIZER;
static int stack_ready;
static FILE *random_device;

static void core_started(void *ignored) {
    (void)ignored;
    pthread_mutex_lock(&ready_lock);
    stack_ready = 1;
    pthread_cond_broadcast(&ready_cond);
    pthread_mutex_unlock(&ready_lock);
}

static void boot_stack(void) {
    random_device = fopen("/dev/urandom", "rb");
    if (random_device) tcpip_init(core_started, NULL);
}

void wireguard_random_bytes(void *out, size_t length) {
    /* WireGuard's RNG interface cannot report a failure: never substitute predictable bytes. */
    if (!random_device || fread(out, 1, length, random_device) != length) abort();
}

unsigned int lwip_port_rand(void) {
    unsigned int result;
    wireguard_random_bytes(&result, sizeof(result));
    return result;
}

uint32_t wireguard_sys_now(void) { return sys_now(); }
bool wireguard_is_under_load(void) { return false; }

void wireguard_tai64n_now(uint8_t *out) {
    struct timespec now;
    clock_gettime(CLOCK_REALTIME, &now);
    uint64_t seconds = UINT64_C(0x400000000000000a) + (uint64_t)now.tv_sec;
    for (unsigned i = 0; i < 8; ++i) out[i] = (uint8_t)(seconds >> (56 - 8 * i));
    for (unsigned i = 0; i < 4; ++i) out[i + 8] = (uint8_t)((uint32_t)now.tv_nsec >> (24 - 8 * i));
}

static err_t send_wireguard_datagram(struct udp_pcb *pcb, struct pbuf *packet, const ip_addr_t *address, u16_t port) {
    (void)pcb;
    if (!underlay || !ip_addr_cmp(address, &peer_address) || port != peer_port) return ERR_RTE;
    uint8_t bytes[1536];
    if (packet->tot_len < 4 || packet->tot_len > sizeof(bytes)) return ERR_BUF;
    if (pbuf_copy_partial(packet, bytes, packet->tot_len, 0) != packet->tot_len) return ERR_BUF;
    /* Cloudflare-issued profiles can supply three transport identification bytes. */
    memcpy(bytes + 1, wire_reserved, sizeof(wire_reserved));
    return underlay(bytes, packet->tot_len) == packet->tot_len ? ERR_OK : ERR_IF;
}

/* Bind upstream WireGuard to the single OS UDP underlay. The IP stack has no direct network interface. */
#define udp_sendto send_wireguard_datagram
#include "wireguardif.c"
#undef udp_sendto

int warp_stack_start(const char *address, const char *dns, const char *endpoint, uint16_t port,
                     const char *private_key, const char *public_key, const uint8_t *preshared,
                     const uint8_t reserved[3], uint16_t mtu, uint16_t keepalive, warp_datagram_sink sink) {
    ip4_addr_t local, mask, gateway;
    ip_addr_t remote, resolver;
    if (!ip4addr_aton(address, &local) || !ipaddr_aton(endpoint, &remote) || !ipaddr_aton(dns, &resolver)) return 0;
    IP4_ADDR(&mask, 255, 255, 255, 255);
    ip4_addr_set_zero(&gateway);
    pthread_once(&stack_once, boot_stack);
    if (!random_device) return 0;
    struct timespec limit;
    clock_gettime(CLOCK_REALTIME, &limit);
    limit.tv_sec += 5;
    pthread_mutex_lock(&ready_lock);
    while (!stack_ready && pthread_cond_timedwait(&ready_cond, &ready_lock, &limit) == 0) {}
    int ready = stack_ready;
    pthread_mutex_unlock(&ready_lock);
    if (!ready) return 0;

    LOCK_TCPIP_CORE();
    if (installed) {
        UNLOCK_TCPIP_CORE();
        return 0;
    }
    peer_address = remote;
    peer_port = port;
    underlay = sink;
    memcpy(wire_reserved, reserved, 3);
    memset(&tunnel, 0, sizeof(tunnel));
    struct wireguardif_init_data data = {private_key, WIREGUARDIF_DEFAULT_PORT, NULL};
    int success = 0;
    if (netif_add(&tunnel, &local, &mask, &gateway, &data, wireguardif_init, ip_input)) {
        installed = 1;
        tunnel.mtu = mtu;
        netif_set_default(&tunnel);
        netif_set_up(&tunnel);
        dns_setserver(0, &resolver);
        struct wireguardif_peer peer;
        wireguardif_peer_init(&peer);
        peer.public_key = public_key;
        peer.preshared_key = preshared;
        peer.endpoint_ip = remote;
        peer.endport_port = port;
        peer.keep_alive = keepalive;
        success = wireguardif_add_peer(&tunnel, &peer, &peer_index) == ERR_OK && peer_index != 0xff
                && wireguardif_connect(&tunnel, peer_index) == ERR_OK;
    }
    UNLOCK_TCPIP_CORE();
    if (!success) warp_stack_stop();
    return success;
}

void warp_stack_packet(const void *data, size_t length) {
    if (length < 4 || length > 1536) return;
    LOCK_TCPIP_CORE();
    if (installed) {
        struct pbuf *packet = pbuf_alloc(PBUF_RAW, (u16_t)length, PBUF_RAM);
        if (packet) {
            if (pbuf_take(packet, data, (u16_t)length) == ERR_OK) {
                struct wireguard_device *device = tunnel.state;
                wireguardif_network_rx(device, device->udp_pcb, packet, &peer_address, peer_port);
            } else pbuf_free(packet);
        }
    }
    UNLOCK_TCPIP_CORE();
}

int warp_stack_ready(void) {
    LOCK_TCPIP_CORE();
    int result = installed && peer_index != 0xff && wireguardif_peer_is_up(&tunnel, peer_index, NULL, NULL) == ERR_OK;
    UNLOCK_TCPIP_CORE();
    return result;
}

void warp_stack_stop(void) {
    if (!installed) return;
    LOCK_TCPIP_CORE();
    struct wireguard_device *device = tunnel.state;
    sys_untimeout(wireguardif_tmr, device);
    udp_remove(device->udp_pcb);
    netif_set_down(&tunnel);
    netif_remove(&tunnel);
    crypto_zero(device, sizeof(*device));
    mem_free(device);
    tunnel.state = NULL;
    installed = 0;
    underlay = NULL;
    peer_index = 0xff;
    UNLOCK_TCPIP_CORE();
}

int warp_stream_connect(const char *host, uint16_t port) {
    struct sockaddr_in address = {0};
    address.sin_len = sizeof(address);
    address.sin_family = AF_INET;
    address.sin_port = lwip_htons(port);
    ip4_addr_t numeric;
    if (ip4addr_aton(host, &numeric)) address.sin_addr.s_addr = ip4_addr_get_u32(&numeric);
    else {
        struct addrinfo hints = {0}, *resolved = NULL;
        hints.ai_family = AF_INET;
        hints.ai_socktype = SOCK_STREAM;
        if (lwip_getaddrinfo(host, NULL, &hints, &resolved) != 0 || !resolved) return -1;
        address.sin_addr = ((struct sockaddr_in *)resolved->ai_addr)->sin_addr;
        lwip_freeaddrinfo(resolved);
    }
    int fd = lwip_socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    unsigned long nonblocking = 1;
    if (lwip_ioctl(fd, FIONBIO, &nonblocking) == 0) {
        int result = lwip_connect(fd, (const struct sockaddr *)&address, sizeof(address));
        if (result == 0) return fd;
        if (errno == EINPROGRESS) {
            struct pollfd waiting = {fd, POLLOUT, 0};
            int error = 0;
            socklen_t length = sizeof(error);
            if (lwip_poll(&waiting, 1, 4000) > 0 && lwip_getsockopt(fd, SOL_SOCKET, SO_ERROR, &error, &length) == 0
                    && error == 0 && (waiting.revents & POLLOUT)) return fd;
        }
    }
    lwip_close(fd);
    return -1;
}

static int stream_result(int result) {
    return result < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) ? WARP_AGAIN : result;
}
int warp_stream_read(int fd, void *data, size_t size) { return stream_result(lwip_recv(fd, data, size, 0)); }
int warp_stream_write(int fd, const void *data, size_t size) { return stream_result(lwip_send(fd, data, size, 0)); }
void warp_stream_finish_write(int fd) { lwip_shutdown(fd, SHUT_WR); }
void warp_stream_close(int fd) { lwip_close(fd); }
