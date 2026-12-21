#include "lwip/sys.h"
#include <errno.h>
#include <stdlib.h>
#include <time.h>

struct holo_sem { pthread_mutex_t lock; pthread_cond_t ready; unsigned count; };
struct holo_mbox {
    pthread_mutex_t lock;
    pthread_cond_t items, space;
    unsigned size, head, used;
    void *queue[];
};

static pthread_mutex_t protect_lock;
static pthread_once_t protect_once = PTHREAD_ONCE_INIT;

static void init_protection(void) {
    pthread_mutexattr_t attr;
    pthread_mutexattr_init(&attr);
    pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_RECURSIVE);
    pthread_mutex_init(&protect_lock, &attr);
    pthread_mutexattr_destroy(&attr);
}

void sys_init(void) { pthread_once(&protect_once, init_protection); }
sys_prot_t sys_arch_protect(void) { sys_init(); pthread_mutex_lock(&protect_lock); return 0; }
void sys_arch_unprotect(sys_prot_t token) { (void)token; pthread_mutex_unlock(&protect_lock); }

u32_t sys_now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (u32_t)((uint64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000);
}

u32_t sys_jiffies(void) { return sys_now(); }

static struct timespec deadline(u32_t ms) {
    struct timespec when;
    clock_gettime(CLOCK_REALTIME, &when);
    when.tv_sec += ms / 1000;
    when.tv_nsec += (long)(ms % 1000) * 1000000L;
    if (when.tv_nsec >= 1000000000L) { when.tv_sec++; when.tv_nsec -= 1000000000L; }
    return when;
}

err_t sys_sem_new(sys_sem_t *out, u8_t count) {
    struct holo_sem *sem = calloc(1, sizeof(*sem));
    if (!sem) return ERR_MEM;
    pthread_mutex_init(&sem->lock, NULL);
    pthread_cond_init(&sem->ready, NULL);
    sem->count = count;
    *out = sem;
    return ERR_OK;
}

void sys_sem_signal(sys_sem_t *sem) {
    pthread_mutex_lock(&(*sem)->lock);
    ++(*sem)->count;
    pthread_cond_signal(&(*sem)->ready);
    pthread_mutex_unlock(&(*sem)->lock);
}

u32_t sys_arch_sem_wait(sys_sem_t *sem, u32_t timeout) {
    struct holo_sem *s = *sem;
    u32_t start = sys_now();
    struct timespec limit = deadline(timeout);
    pthread_mutex_lock(&s->lock);
    while (!s->count) {
        int result = timeout ? pthread_cond_timedwait(&s->ready, &s->lock, &limit)
                             : pthread_cond_wait(&s->ready, &s->lock);
        if (result != 0 && !s->count) { pthread_mutex_unlock(&s->lock); return SYS_ARCH_TIMEOUT; }
    }
    --s->count;
    pthread_mutex_unlock(&s->lock);
    return sys_now() - start;
}

void sys_sem_free(sys_sem_t *sem) {
    pthread_cond_destroy(&(*sem)->ready);
    pthread_mutex_destroy(&(*sem)->lock);
    free(*sem);
    *sem = NULL;
}

err_t sys_mutex_new(sys_mutex_t *out) {
    *out = malloc(sizeof(**out));
    if (!*out) return ERR_MEM;
    pthread_mutex_init(*out, NULL);
    return ERR_OK;
}
void sys_mutex_lock(sys_mutex_t *m) { pthread_mutex_lock(*m); }
void sys_mutex_unlock(sys_mutex_t *m) { pthread_mutex_unlock(*m); }
void sys_mutex_free(sys_mutex_t *m) { pthread_mutex_destroy(*m); free(*m); *m = NULL; }

err_t sys_mbox_new(sys_mbox_t *out, int size) {
    if (size < 1) size = 8;
    struct holo_mbox *m = calloc(1, sizeof(*m) + (size_t)size * sizeof(void *));
    if (!m) return ERR_MEM;
    m->size = (unsigned)size;
    pthread_mutex_init(&m->lock, NULL);
    pthread_cond_init(&m->items, NULL);
    pthread_cond_init(&m->space, NULL);
    *out = m;
    return ERR_OK;
}

static void enqueue(struct holo_mbox *m, void *data) {
    m->queue[(m->head + m->used) % m->size] = data;
    ++m->used;
    pthread_cond_signal(&m->items);
}

void sys_mbox_post(sys_mbox_t *mbox, void *data) {
    struct holo_mbox *m = *mbox;
    pthread_mutex_lock(&m->lock);
    while (m->used == m->size) pthread_cond_wait(&m->space, &m->lock);
    enqueue(m, data);
    pthread_mutex_unlock(&m->lock);
}

err_t sys_mbox_trypost(sys_mbox_t *mbox, void *data) {
    struct holo_mbox *m = *mbox;
    pthread_mutex_lock(&m->lock);
    err_t result = ERR_MEM;
    if (m->used < m->size) { enqueue(m, data); result = ERR_OK; }
    pthread_mutex_unlock(&m->lock);
    return result;
}

err_t sys_mbox_trypost_fromisr(sys_mbox_t *mbox, void *data) { return sys_mbox_trypost(mbox, data); }

static void take(struct holo_mbox *m, void **data) {
    if (data) *data = m->queue[m->head];
    m->head = (m->head + 1) % m->size;
    --m->used;
    pthread_cond_signal(&m->space);
}

u32_t sys_arch_mbox_tryfetch(sys_mbox_t *mbox, void **data) {
    struct holo_mbox *m = *mbox;
    pthread_mutex_lock(&m->lock);
    u32_t result = SYS_MBOX_EMPTY;
    if (m->used) { take(m, data); result = 0; }
    pthread_mutex_unlock(&m->lock);
    return result;
}

u32_t sys_arch_mbox_fetch(sys_mbox_t *mbox, void **data, u32_t timeout) {
    struct holo_mbox *m = *mbox;
    u32_t start = sys_now();
    struct timespec limit = deadline(timeout);
    pthread_mutex_lock(&m->lock);
    while (!m->used) {
        int result = timeout ? pthread_cond_timedwait(&m->items, &m->lock, &limit)
                             : pthread_cond_wait(&m->items, &m->lock);
        if (result != 0 && !m->used) { pthread_mutex_unlock(&m->lock); return SYS_ARCH_TIMEOUT; }
    }
    take(m, data);
    pthread_mutex_unlock(&m->lock);
    return sys_now() - start;
}

void sys_mbox_free(sys_mbox_t *mbox) {
    struct holo_mbox *m = *mbox;
    pthread_cond_destroy(&m->items);
    pthread_cond_destroy(&m->space);
    pthread_mutex_destroy(&m->lock);
    free(m);
    *mbox = NULL;
}

struct lwip_thread_args { lwip_thread_fn fn; void *arg; };
static void *thread_entry(void *data) {
    struct lwip_thread_args args = *(struct lwip_thread_args *)data;
    free(data);
    args.fn(args.arg);
    return NULL;
}

sys_thread_t sys_thread_new(const char *name, lwip_thread_fn fn, void *arg, int stack, int priority) {
    (void)name; (void)priority;
    struct lwip_thread_args *args = malloc(sizeof(*args));
    if (!args) return (sys_thread_t)0;
    args->fn = fn; args->arg = arg;
    pthread_t thread = (pthread_t)0;
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    if (stack > 0) pthread_attr_setstacksize(&attr, (size_t)stack);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    if (pthread_create(&thread, &attr, thread_entry, args) != 0) { free(args); thread = (pthread_t)0; }
    pthread_attr_destroy(&attr);
    return thread;
}
