#ifndef HOLOGRAM_WARP_STACK_H
#define HOLOGRAM_WARP_STACK_H

#include <stddef.h>
#include <stdint.h>

typedef int (*warp_datagram_sink)(const void *data, size_t len);

int warp_stack_start(const char *address, const char *dns, const char *endpoint, uint16_t port,
                     const char *private_key, const char *public_key, const uint8_t *preshared,
                     const uint8_t reserved[3], uint16_t mtu, uint16_t keepalive, warp_datagram_sink sink);
void warp_stack_packet(const void *data, size_t length);
int warp_stack_ready(void);
void warp_stack_stop(void);

/* These descriptors are lwIP sockets, not operating-system descriptors. */
#define WARP_AGAIN (-2)
int warp_stream_connect(const char *host, uint16_t port);
int warp_stream_read(int stream, void *data, size_t count);
int warp_stream_write(int stream, const void *data, size_t count);
void warp_stream_finish_write(int stream);
void warp_stream_close(int stream);

#endif
