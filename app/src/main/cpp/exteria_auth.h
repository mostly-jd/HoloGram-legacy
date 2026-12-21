#ifndef EXTERIA_AUTH_H
#define EXTERIA_AUTH_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum exteria_status {
    EXTERIA_OK = 0,
    EXTERIA_E_ARG = -1,
    EXTERIA_E_STATE = -2,
    EXTERIA_E_NOMEM = -3,
    EXTERIA_E_LIMIT = -4,
    EXTERIA_E_MALFORMED = -5,
    EXTERIA_E_UNSUPPORTED = -6,
    EXTERIA_E_TIMEOUT = -7,
    EXTERIA_E_RETRY = -8,
    EXTERIA_E_NOTFOUND = -9,
    EXTERIA_E_RPC = -10
} exteria_status;

typedef enum exteria_auth_state {
    EXTERIA_AUTH_IDLE = 0,
    EXTERIA_AUTH_WAITING = 1,
    EXTERIA_AUTH_CODE = 2,
    EXTERIA_AUTH_PASSWORD = 3,
    EXTERIA_AUTH_RECOVERY = 4,
    EXTERIA_AUTH_SIGNUP = 5,
    EXTERIA_AUTH_QR = 6,
    EXTERIA_AUTH_EMAIL_SETUP = 7,
    EXTERIA_AUTH_EMAIL_CODE = 8,
    EXTERIA_AUTH_MIGRATE = 9,
    EXTERIA_AUTH_FLOOD_WAIT = 10,
    EXTERIA_AUTH_AUTHORIZED = 11
} exteria_auth_state;

typedef struct exteria_clock {
    void *ctx;
    uint64_t (*monotonic_ms)(void *ctx);
    uint64_t (*realtime_ms)(void *ctx);
} exteria_clock;

extern const exteria_clock exteria_system_clock;

typedef struct exteria_arena {
    uint8_t *buf;
    size_t cap;
    size_t used;
} exteria_arena;

typedef struct exteria_writer {
    uint8_t *data;
    size_t cap;
    size_t len;
} exteria_writer;

typedef struct exteria_tl_field {
    const char *name;
    struct exteria_tl_value *value;
} exteria_tl_field;

typedef struct exteria_tl_value {
    uint32_t constructor_id;
    const char *type_name;
    exteria_tl_field *fields;
    size_t field_count;
    size_t field_cap;
} exteria_tl_value;

typedef struct exteria_mt_rpc_result {
    exteria_status status;
    const exteria_tl_value *value;
    const char *error_text;
} exteria_mt_rpc_result;

typedef struct exteria_srp_proof {
    int64_t id;
    uint8_t A[256];
    uint8_t M1[32];
} exteria_srp_proof;

typedef struct exteria_auth_events {
    void *ctx;
    exteria_status (*submit)(void *ctx, uint64_t id, const exteria_tl_value *request);
    void (*cancel)(void *ctx, uint64_t id);
    void (*changed)(void *ctx, exteria_auth_state state, exteria_status status,
                    const exteria_tl_value *value, const char *error);
} exteria_auth_events;

typedef struct exteria_auth {
    int32_t api_id;
    char api_hash[33];
    const exteria_clock *clock;
    exteria_auth_events events;

    exteria_auth_state state;
    exteria_auth_state resume_state;
    uint64_t generation;
    uint64_t pending;
    uint32_t operation;
    uint64_t wait_until;
    uint64_t resend_at;
    uint64_t qr_expires;
    int64_t server_time_offset_ms;

    int32_t migrate_dc;
    uint32_t migrations;
    int qr;
    int qr_import;
    int qr_refresh;

    char phone[40];
    char code_hash[128];

    exteria_writer retry;
    exteria_arena password_arena;
    const exteria_tl_value *password_info;
} exteria_auth;

void exteria_wipe(void *ptr, size_t len);
void exteria_arena_init(exteria_arena *arena, size_t cap);
void exteria_arena_free(exteria_arena *arena);
void exteria_writer_init(exteria_writer *w, size_t cap);
void exteria_writer_free(exteria_writer *w);

exteria_tl_value *exteria_tl_new_obj(exteria_arena *arena, const char *type_name);
uint32_t exteria_tl_id(const exteria_tl_value *v);
int exteria_tl_is(const exteria_tl_value *v, uint32_t id);
int exteria_tl_has(const exteria_tl_value *v, const char *field);
const exteria_tl_value *exteria_tl_get(const exteria_tl_value *v, const char *field);
exteria_status exteria_tl_get_i32(const exteria_tl_value *v, const char *field, int32_t *out);
exteria_status exteria_tl_get_i64(const exteria_tl_value *v, const char *field, int64_t *out);
exteria_status exteria_tl_get_str(const exteria_tl_value *v, const char *field, const char **out);
exteria_status exteria_tl_get_bytes(const exteria_tl_value *v, const char *field, const uint8_t **out, size_t *len);

exteria_status exteria_tl_set(exteria_tl_value *v, const char *field, exteria_tl_value *child);
exteria_status exteria_tl_set_i32(exteria_arena *arena, exteria_tl_value *v, const char *field, int32_t val);
exteria_status exteria_tl_set_i64(exteria_arena *arena, exteria_tl_value *v, const char *field, int64_t val);
exteria_status exteria_tl_set_str(exteria_arena *arena, exteria_tl_value *v, const char *field, const char *val);
exteria_status exteria_tl_set_bytes(exteria_arena *arena, exteria_tl_value *v, const char *field, const uint8_t *data, size_t len);
exteria_status exteria_tl_set_i64_vec(exteria_arena *arena, exteria_tl_value *v, const char *field, const int64_t *vals, uint32_t count);

#define EXTERIA_TL_REF_ANY 0u
exteria_status exteria_tl_encode(const exteria_tl_value *v, exteria_writer *w, void *unused);
exteria_status exteria_tl_decode_all(exteria_arena *arena, void *unused, uint32_t expected_id,
                                     const uint8_t *data, size_t len, const exteria_tl_value **out);

exteria_status exteria_srp_check(const exteria_tl_value *password_info, const uint8_t *password, size_t len, exteria_srp_proof *out);
void exteria_mt_rpc_error_split(const char *error_text, char *name, size_t name_cap, int32_t *number);

exteria_status exteria_auth_init(exteria_auth *a, int32_t api_id, const char *api_hash,
                                const exteria_clock *clock, const exteria_auth_events *events);
void exteria_auth_cancel(exteria_auth *a);
void exteria_auth_free(exteria_auth *a);

exteria_status exteria_auth_phone(exteria_auth *a, const char *phone, const exteria_tl_value *settings);
exteria_status exteria_auth_code(exteria_auth *a, const char *code, const exteria_tl_value *email_verification);
exteria_status exteria_auth_resend(exteria_auth *a, const char *reason);
exteria_status exteria_auth_signup(exteria_auth *a, const char *first_name, const char *last_name);
exteria_status exteria_auth_password(exteria_auth *a, const uint8_t *password, size_t len);
exteria_status exteria_auth_recovery(exteria_auth *a);
exteria_status exteria_auth_recover_code(exteria_auth *a, const char *code);
exteria_status exteria_auth_email(exteria_auth *a, const char *email);
exteria_status exteria_auth_email_code(exteria_auth *a, const exteria_tl_value *verification);
exteria_status exteria_auth_qr(exteria_auth *a, const int64_t *except_ids, uint32_t count);
exteria_status exteria_auth_qr_refresh(exteria_auth *a);
exteria_status exteria_auth_resume(exteria_auth *a);
exteria_status exteria_auth_result(exteria_auth *a, uint64_t id, const exteria_mt_rpc_result *r);
exteria_status exteria_auth_tick(exteria_auth *a);
uint32_t exteria_auth_next_ms(const exteria_auth *a);
exteria_status exteria_auth_qr_url(const exteria_tl_value *v, char *out, size_t cap);

#ifdef __cplusplus
}
#endif

#endif /* EXTERIA_AUTH_H */
