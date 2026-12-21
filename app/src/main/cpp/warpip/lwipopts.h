#ifndef HOLOGRAM_LWIPOPTS_H
#define HOLOGRAM_LWIPOPTS_H

#define NO_SYS                    0
#define SYS_LIGHTWEIGHT_PROT      1
#define LWIP_TCPIP_CORE_LOCKING   1
#define MEM_LIBC_MALLOC           1
#if defined(__LP64__)
#define MEM_ALIGNMENT             8
#else
#define MEM_ALIGNMENT             4
#endif
#define MEMP_NUM_TCP_PCB          16
#define MEMP_NUM_NETCONN          16
#define MEMP_NUM_UDP_PCB          8
#define MEMP_NUM_TCP_SEG          64
#define PBUF_POOL_SIZE            48
#define PBUF_POOL_BUFSIZE         1536
#define TCP_MSS                   1200
#define TCP_WND                   (8 * TCP_MSS)
#define TCP_SND_BUF               (8 * TCP_MSS)
#define LWIP_IPV4                 1
#define LWIP_IPV6                 0
#define LWIP_TCP                  1
#define LWIP_UDP                  1
#define LWIP_DNS                  1
#define DNS_MAX_RETRIES           3
#define LWIP_ICMP                 1
#define LWIP_ETHERNET             0
#define LWIP_ARP                  0
#define LWIP_DHCP                 0
#define LWIP_NETCONN              1
#define LWIP_SOCKET               1
#define LWIP_COMPAT_SOCKETS       0
#define LWIP_POSIX_SOCKETS_IO_NAMES 0
#define LWIP_SOCKET_OFFSET        1000
#define LWIP_SO_RCVTIMEO          1
#define LWIP_SO_SNDTIMEO          1
#define TCPIP_THREAD_NAME         "hologram-ip"
#define TCPIP_THREAD_STACKSIZE    65536
#define TCPIP_MBOX_SIZE           32
#define DEFAULT_TCP_RECVMBOX_SIZE 12
#define DEFAULT_UDP_RECVMBOX_SIZE  8
#define DEFAULT_ACCEPTMBOX_SIZE   4

#endif
