#ifndef HOLOGRAM_LWIP_CC_H
#define HOLOGRAM_LWIP_CC_H

#include <sys/time.h>
#include <sys/types.h>
#define SOCKLEN_T_DEFINED 1
#define LWIP_TIMEVAL_PRIVATE 0
#define LWIP_ERRNO_STDINCLUDE 1
unsigned int lwip_port_rand(void);
#define LWIP_RAND() lwip_port_rand()

#endif
