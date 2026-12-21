#include "exteria_auth.h"
#include "exteria_tl_ids.h"

#include <stdlib.h>
#include <string.h>
#include <time.h>

static uint64_t sys_monotonic_ms(void *ctx) {
    struct timespec ts;
    (void)ctx;
#ifdef CLOCK_MONOTONIC
    if (clock_gettime(CLOCK_MONOTONIC, &ts) == 0) {
        return (uint64_t)ts.tv_sec * 1000ull + (uint64_t)(ts.tv_nsec / 1000000ull);
    }
#endif
    return (uint64_t)time(NULL) * 1000ull;
}

static uint64_t sys_realtime_ms(void *ctx) {
    struct timespec ts;
    (void)ctx;
#ifdef CLOCK_REALTIME
    if (clock_gettime(CLOCK_REALTIME, &ts) == 0) {
        return (uint64_t)ts.tv_sec * 1000ull + (uint64_t)(ts.tv_nsec / 1000000ull);
    }
#endif
    return (uint64_t)time(NULL) * 1000ull;
}

const exteria_clock exteria_system_clock = {
    NULL,
    sys_monotonic_ms,
    sys_realtime_ms
};

void exteria_wipe(void *ptr, size_t len) {
    volatile uint8_t *p = (volatile uint8_t *)ptr;
    if (!p) return;
    while (len--) *p++ = 0;
}

void exteria_arena_init(exteria_arena *arena, size_t cap) {
    if (!arena) return;
    arena->buf = cap ? (uint8_t *)calloc(1, cap) : NULL;
    arena->cap = arena->buf ? cap : 0;
    arena->used = 0;
}

void exteria_arena_free(exteria_arena *arena) {
    if (!arena) return;
    if (arena->buf) {
        exteria_wipe(arena->buf, arena->cap);
        free(arena->buf);
    }
    arena->buf = NULL;
    arena->cap = 0;
    arena->used = 0;
}

static void *arena_alloc(exteria_arena *arena, size_t size) {
    size_t aligned = (size + 7u) & ~7u;
    void *p;
    if (!arena || !arena->buf || arena->used + aligned > arena->cap) return NULL;
    p = arena->buf + arena->used;
    arena->used += aligned;
    return p;
}

static char *arena_strdup(exteria_arena *arena, const char *s) {
    size_t n;
    char *d;
    if (!s) return NULL;
    n = strlen(s);
    d = (char *)arena_alloc(arena, n + 1);
    if (d) memcpy(d, s, n + 1);
    return d;
}

void exteria_writer_init(exteria_writer *w, size_t cap) {
    if (!w) return;
    w->data = cap ? (uint8_t *)calloc(1, cap) : NULL;
    w->cap = w->data ? cap : 0;
    w->len = 0;
}

void exteria_writer_free(exteria_writer *w) {
    if (!w) return;
    if (w->data) {
        exteria_wipe(w->data, w->cap);
        free(w->data);
    }
    w->data = NULL;
    w->cap = 0;
    w->len = 0;
}

typedef enum tl_kind {
    TL_KIND_OBJ = 1,
    TL_KIND_I32 = 2,
    TL_KIND_I64 = 3,
    TL_KIND_STR = 4,
    TL_KIND_BYTES = 5,
    TL_KIND_I64_VEC = 6
} tl_kind;

typedef struct tl_node {
    exteria_tl_value pub;
    tl_kind kind;
    int32_t i32_val;
    int64_t i64_val;
    const char *str_val;
    const uint8_t *bytes_val;
    size_t bytes_len;
    const int64_t *vec_val;
    uint32_t vec_len;
} tl_node;

static uint32_t id_from_name(const char *name) {
    if (!name) return 0;
    if (!strcmp(name, "auth.sendCode")) return EXTERIA_TL_ID_auth_sendCode;
    if (!strcmp(name, "codeSettings")) return EXTERIA_TL_ID_codeSettings;
    if (!strcmp(name, "auth.signIn")) return EXTERIA_TL_ID_auth_signIn;
    if (!strcmp(name, "auth.resendCode")) return EXTERIA_TL_ID_auth_resendCode;
    if (!strcmp(name, "auth.signUp")) return EXTERIA_TL_ID_auth_signUp;
    if (!strcmp(name, "auth.checkPassword")) return EXTERIA_TL_ID_auth_checkPassword;
    if (!strcmp(name, "inputCheckPasswordSRP")) return EXTERIA_TL_ID_inputCheckPasswordSRP;
    if (!strcmp(name, "account.getPassword")) return EXTERIA_TL_ID_account_getPassword;
    if (!strcmp(name, "account.password")) return EXTERIA_TL_ID_account_password;
    if (!strcmp(name, "auth.requestPasswordRecovery")) return EXTERIA_TL_ID_auth_requestPasswordRecovery;
    if (!strcmp(name, "auth.recoverPassword")) return EXTERIA_TL_ID_auth_recoverPassword;
    if (!strcmp(name, "auth.passwordRecovery")) return EXTERIA_TL_ID_auth_passwordRecovery;
    if (!strcmp(name, "account.sendVerifyEmailCode")) return EXTERIA_TL_ID_account_sendVerifyEmailCode;
    if (!strcmp(name, "account.verifyEmail")) return EXTERIA_TL_ID_account_verifyEmail;
    if (!strcmp(name, "emailVerifyPurposeLoginSetup")) return EXTERIA_TL_ID_emailVerifyPurposeLoginSetup;
    if (!strcmp(name, "account.sentEmailCode")) return EXTERIA_TL_ID_account_sentEmailCode;
    if (!strcmp(name, "account.emailVerifiedLogin")) return EXTERIA_TL_ID_account_emailVerifiedLogin;
    if (!strcmp(name, "auth.exportLoginToken")) return EXTERIA_TL_ID_auth_exportLoginToken;
    if (!strcmp(name, "auth.importLoginToken")) return EXTERIA_TL_ID_auth_importLoginToken;
    if (!strcmp(name, "auth.loginToken")) return EXTERIA_TL_ID_auth_loginToken;
    if (!strcmp(name, "auth.loginTokenMigrateTo")) return EXTERIA_TL_ID_auth_loginTokenMigrateTo;
    if (!strcmp(name, "auth.loginTokenSuccess")) return EXTERIA_TL_ID_auth_loginTokenSuccess;
    if (!strcmp(name, "auth.sentCode")) return EXTERIA_TL_ID_auth_sentCode;
    if (!strcmp(name, "auth.sentCodeSuccess")) return EXTERIA_TL_ID_auth_sentCodeSuccess;
    if (!strcmp(name, "auth.sentCodeTypeSetUpEmailRequired")) return EXTERIA_TL_ID_auth_sentCodeTypeSetUpEmailRequired;
    if (!strcmp(name, "auth.authorization")) return EXTERIA_TL_ID_auth_authorization;
    if (!strcmp(name, "auth.authorizationSignUpRequired")) return EXTERIA_TL_ID_auth_authorizationSignUpRequired;
    return 0;
}

exteria_tl_value *exteria_tl_new_obj(exteria_arena *arena, const char *type_name) {
    tl_node *n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    if (!n) return NULL;
    n->kind = TL_KIND_OBJ;
    n->pub.constructor_id = id_from_name(type_name);
    n->pub.type_name = arena_strdup(arena, type_name ? type_name : "");
    n->pub.field_cap = 16;
    n->pub.fields = (exteria_tl_field *)arena_alloc(arena, sizeof(exteria_tl_field) * n->pub.field_cap);
    if (!n->pub.fields) return NULL;
    return &n->pub;
}

uint32_t exteria_tl_id(const exteria_tl_value *v) {
    return v ? v->constructor_id : 0u;
}

int exteria_tl_is(const exteria_tl_value *v, uint32_t id) {
    return v && v->constructor_id == id;
}

const exteria_tl_value *exteria_tl_get(const exteria_tl_value *v, const char *field) {
    size_t i;
    if (!v || !field) return NULL;
    for (i = 0; i < v->field_count; ++i) {
        if (v->fields[i].name && !strcmp(v->fields[i].name, field)) return v->fields[i].value;
    }
    return NULL;
}

int exteria_tl_has(const exteria_tl_value *v, const char *field) {
    return exteria_tl_get(v, field) != NULL;
}

exteria_status exteria_tl_get_i32(const exteria_tl_value *v, const char *field, int32_t *out) {
    const exteria_tl_value *c = exteria_tl_get(v, field);
    const tl_node *n = (const tl_node *)c;
    if (!n || n->kind != TL_KIND_I32 || !out) return EXTERIA_E_NOTFOUND;
    *out = n->i32_val;
    return EXTERIA_OK;
}

exteria_status exteria_tl_get_i64(const exteria_tl_value *v, const char *field, int64_t *out) {
    const exteria_tl_value *c = exteria_tl_get(v, field);
    const tl_node *n = (const tl_node *)c;
    if (!n || n->kind != TL_KIND_I64 || !out) return EXTERIA_E_NOTFOUND;
    *out = n->i64_val;
    return EXTERIA_OK;
}

exteria_status exteria_tl_get_str(const exteria_tl_value *v, const char *field, const char **out) {
    const exteria_tl_value *c = exteria_tl_get(v, field);
    const tl_node *n = (const tl_node *)c;
    if (!n || n->kind != TL_KIND_STR || !out) return EXTERIA_E_NOTFOUND;
    *out = n->str_val;
    return EXTERIA_OK;
}

exteria_status exteria_tl_get_bytes(const exteria_tl_value *v, const char *field, const uint8_t **out, size_t *len) {
    const exteria_tl_value *c = exteria_tl_get(v, field);
    const tl_node *n = (const tl_node *)c;
    if (!n || !out || !len) return EXTERIA_E_NOTFOUND;
    if (n->kind == TL_KIND_BYTES) {
        *out = n->bytes_val;
        *len = n->bytes_len;
        return EXTERIA_OK;
    }
    if (n->kind == TL_KIND_STR && n->str_val) {
        *out = (const uint8_t *)n->str_val;
        *len = strlen(n->str_val);
        return EXTERIA_OK;
    }
    return EXTERIA_E_NOTFOUND;
}

exteria_status exteria_tl_set(exteria_tl_value *v, const char *field, exteria_tl_value *child) {
    size_t i;
    if (!v || !field || !child) return EXTERIA_E_ARG;
    for (i = 0; i < v->field_count; ++i) {
        if (v->fields[i].name && !strcmp(v->fields[i].name, field)) {
            v->fields[i].value = child;
            return EXTERIA_OK;
        }
    }
    if (v->field_count >= v->field_cap) return EXTERIA_E_LIMIT;
    v->fields[v->field_count].name = field;
    v->fields[v->field_count].value = child;
    v->field_count++;
    return EXTERIA_OK;
}

exteria_status exteria_tl_set_i32(exteria_arena *arena, exteria_tl_value *v, const char *field, int32_t val) {
    tl_node *n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    char *fn = arena_strdup(arena, field);
    if (!n || !fn) return EXTERIA_E_NOMEM;
    n->kind = TL_KIND_I32;
    n->i32_val = val;
    return exteria_tl_set(v, fn, &n->pub);
}

exteria_status exteria_tl_set_i64(exteria_arena *arena, exteria_tl_value *v, const char *field, int64_t val) {
    tl_node *n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    char *fn = arena_strdup(arena, field);
    if (!n || !fn) return EXTERIA_E_NOMEM;
    n->kind = TL_KIND_I64;
    n->i64_val = val;
    return exteria_tl_set(v, fn, &n->pub);
}

exteria_status exteria_tl_set_str(exteria_arena *arena, exteria_tl_value *v, const char *field, const char *val) {
    tl_node *n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    char *fn = arena_strdup(arena, field);
    char *sv = arena_strdup(arena, val ? val : "");
    if (!n || !fn || !sv) return EXTERIA_E_NOMEM;
    n->kind = TL_KIND_STR;
    n->str_val = sv;
    return exteria_tl_set(v, fn, &n->pub);
}

exteria_status exteria_tl_set_bytes(exteria_arena *arena, exteria_tl_value *v, const char *field, const uint8_t *data, size_t len) {
    tl_node *n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    char *fn = arena_strdup(arena, field);
    uint8_t *buf = len ? (uint8_t *)arena_alloc(arena, len) : NULL;
    if (!n || !fn || (len && !buf)) return EXTERIA_E_NOMEM;
    if (len) memcpy(buf, data, len);
    n->kind = TL_KIND_BYTES;
    n->bytes_val = buf;
    n->bytes_len = len;
    return exteria_tl_set(v, fn, &n->pub);
}

exteria_status exteria_tl_set_i64_vec(exteria_arena *arena, exteria_tl_value *v, const char *field, const int64_t *vals, uint32_t count) {
    tl_node *n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    char *fn = arena_strdup(arena, field);
    int64_t *buf = count ? (int64_t *)arena_alloc(arena, sizeof(int64_t) * count) : NULL;
    if (!n || !fn || (count && !buf)) return EXTERIA_E_NOMEM;
    if (count) memcpy(buf, vals, sizeof(int64_t) * count);
    n->kind = TL_KIND_I64_VEC;
    n->vec_val = buf;
    n->vec_len = count;
    return exteria_tl_set(v, fn, &n->pub);
}

static exteria_status write_raw(exteria_writer *w, const void *src, size_t len) {
    if (!w || !w->data || w->len + len > w->cap) return EXTERIA_E_LIMIT;
    if (len) memcpy(w->data + w->len, src, len);
    w->len += len;
    return EXTERIA_OK;
}

static exteria_status encode_node(const tl_node *n, exteria_writer *w) {
    exteria_status st;
    uint8_t k;
    uint32_t u32;
    size_t i;
    if (!n) return EXTERIA_E_ARG;
    k = (uint8_t)n->kind;
    st = write_raw(w, &k, 1);
    if (st != EXTERIA_OK) return st;
    switch (n->kind) {
        case TL_KIND_OBJ: {
            const char *tn = n->pub.type_name ? n->pub.type_name : "";
            u32 = n->pub.constructor_id;
            st = write_raw(w, &u32, 4);
            if (st != EXTERIA_OK) return st;
            u32 = (uint32_t)strlen(tn);
            st = write_raw(w, &u32, 4);
            if (st == EXTERIA_OK) st = write_raw(w, tn, u32);
            if (st != EXTERIA_OK) return st;
            u32 = (uint32_t)n->pub.field_count;
            st = write_raw(w, &u32, 4);
            if (st != EXTERIA_OK) return st;
            for (i = 0; i < n->pub.field_count; ++i) {
                const char *fn = n->pub.fields[i].name ? n->pub.fields[i].name : "";
                u32 = (uint32_t)strlen(fn);
                st = write_raw(w, &u32, 4);
                if (st == EXTERIA_OK) st = write_raw(w, fn, u32);
                if (st == EXTERIA_OK) st = encode_node((const tl_node *)n->pub.fields[i].value, w);
                if (st != EXTERIA_OK) return st;
            }
            return EXTERIA_OK;
        }
        case TL_KIND_I32:
            return write_raw(w, &n->i32_val, 4);
        case TL_KIND_I64:
            return write_raw(w, &n->i64_val, 8);
        case TL_KIND_STR: {
            const char *s = n->str_val ? n->str_val : "";
            u32 = (uint32_t)strlen(s);
            st = write_raw(w, &u32, 4);
            return st == EXTERIA_OK ? write_raw(w, s, u32) : st;
        }
        case TL_KIND_BYTES:
            u32 = (uint32_t)n->bytes_len;
            st = write_raw(w, &u32, 4);
            return st == EXTERIA_OK ? write_raw(w, n->bytes_val, u32) : st;
        case TL_KIND_I64_VEC:
            u32 = n->vec_len;
            st = write_raw(w, &u32, 4);
            return st == EXTERIA_OK ? write_raw(w, n->vec_val, sizeof(int64_t) * u32) : st;
        default:
            return EXTERIA_E_MALFORMED;
    }
}

exteria_status exteria_tl_encode(const exteria_tl_value *v, exteria_writer *w, void *unused) {
    (void)unused;
    if (!v || !w) return EXTERIA_E_ARG;
    return encode_node((const tl_node *)v, w);
}

static exteria_status decode_node(exteria_arena *arena, const uint8_t *data, size_t len, size_t *off, exteria_tl_value **out) {
    uint8_t k;
    uint32_t u32, i;
    tl_node *n;
    if (*off + 1 > len) return EXTERIA_E_MALFORMED;
    k = data[(*off)++];
    n = (tl_node *)arena_alloc(arena, sizeof(tl_node));
    if (!n) return EXTERIA_E_NOMEM;
    n->kind = (tl_kind)k;
    switch (k) {
        case TL_KIND_OBJ: {
            char *tn;
            if (*off + 8 > len) return EXTERIA_E_MALFORMED;
            memcpy(&n->pub.constructor_id, data + *off, 4); *off += 4;
            memcpy(&u32, data + *off, 4); *off += 4;
            if (*off + u32 + 4 > len) return EXTERIA_E_MALFORMED;
            tn = (char *)arena_alloc(arena, u32 + 1);
            if (!tn) return EXTERIA_E_NOMEM;
            memcpy(tn, data + *off, u32); tn[u32] = 0; *off += u32;
            n->pub.type_name = tn;
            memcpy(&u32, data + *off, 4); *off += 4;
            n->pub.field_cap = u32 > 16 ? u32 : 16;
            n->pub.fields = (exteria_tl_field *)arena_alloc(arena, sizeof(exteria_tl_field) * n->pub.field_cap);
            if (!n->pub.fields) return EXTERIA_E_NOMEM;
            for (i = 0; i < u32; ++i) {
                uint32_t flen;
                char *fn;
                exteria_tl_value *child = NULL;
                exteria_status st;
                if (*off + 4 > len) return EXTERIA_E_MALFORMED;
                memcpy(&flen, data + *off, 4); *off += 4;
                if (*off + flen > len) return EXTERIA_E_MALFORMED;
                fn = (char *)arena_alloc(arena, flen + 1);
                if (!fn) return EXTERIA_E_NOMEM;
                memcpy(fn, data + *off, flen); fn[flen] = 0; *off += flen;
                st = decode_node(arena, data, len, off, &child);
                if (st != EXTERIA_OK) return st;
                st = exteria_tl_set(&n->pub, fn, child);
                if (st != EXTERIA_OK) return st;
            }
            *out = &n->pub;
            return EXTERIA_OK;
        }
        case TL_KIND_I32:
            if (*off + 4 > len) return EXTERIA_E_MALFORMED;
            memcpy(&n->i32_val, data + *off, 4); *off += 4;
            *out = &n->pub;
            return EXTERIA_OK;
        case TL_KIND_I64:
            if (*off + 8 > len) return EXTERIA_E_MALFORMED;
            memcpy(&n->i64_val, data + *off, 8); *off += 8;
            *out = &n->pub;
            return EXTERIA_OK;
        case TL_KIND_STR: {
            char *s;
            if (*off + 4 > len) return EXTERIA_E_MALFORMED;
            memcpy(&u32, data + *off, 4); *off += 4;
            if (*off + u32 > len) return EXTERIA_E_MALFORMED;
            s = (char *)arena_alloc(arena, u32 + 1);
            if (!s) return EXTERIA_E_NOMEM;
            memcpy(s, data + *off, u32); s[u32] = 0; *off += u32;
            n->str_val = s;
            *out = &n->pub;
            return EXTERIA_OK;
        }
        case TL_KIND_BYTES: {
            uint8_t *b = NULL;
            if (*off + 4 > len) return EXTERIA_E_MALFORMED;
            memcpy(&u32, data + *off, 4); *off += 4;
            if (*off + u32 > len) return EXTERIA_E_MALFORMED;
            if (u32) {
                b = (uint8_t *)arena_alloc(arena, u32);
                if (!b) return EXTERIA_E_NOMEM;
                memcpy(b, data + *off, u32); *off += u32;
            }
            n->bytes_val = b;
            n->bytes_len = u32;
            *out = &n->pub;
            return EXTERIA_OK;
        }
        case TL_KIND_I64_VEC: {
            int64_t *v = NULL;
            if (*off + 4 > len) return EXTERIA_E_MALFORMED;
            memcpy(&u32, data + *off, 4); *off += 4;
            if (*off + (size_t)u32 * 8 > len) return EXTERIA_E_MALFORMED;
            if (u32) {
                v = (int64_t *)arena_alloc(arena, (size_t)u32 * 8);
                if (!v) return EXTERIA_E_NOMEM;
                memcpy(v, data + *off, (size_t)u32 * 8); *off += (size_t)u32 * 8;
            }
            n->vec_val = v;
            n->vec_len = u32;
            *out = &n->pub;
            return EXTERIA_OK;
        }
        default:
            return EXTERIA_E_MALFORMED;
    }
}

exteria_status exteria_tl_decode_all(exteria_arena *arena, void *unused, uint32_t expected_id,
                                     const uint8_t *data, size_t len, const exteria_tl_value **out) {
    size_t off = 0;
    exteria_tl_value *val = NULL;
    exteria_status st;
    (void)unused;
    if (!arena || !data || !out) return EXTERIA_E_ARG;
    st = decode_node(arena, data, len, &off, &val);
    if (st != EXTERIA_OK) return st;
    if (off != len) return EXTERIA_E_MALFORMED;
    if (expected_id != EXTERIA_TL_REF_ANY && (!val || val->constructor_id != expected_id)) return EXTERIA_E_MALFORMED;
    *out = val;
    return EXTERIA_OK;
}

void exteria_mt_rpc_error_split(const char *error_text, char *name, size_t name_cap, int32_t *number) {
    const char *p, *end;
    size_t n = 0;
    if (name && name_cap) name[0] = 0;
    if (number) *number = 0;
    if (!error_text) return;
    p = error_text;
    while (*p && *p != ':') {
        if (*p >= 'A' && *p <= 'Z') {
            end = p;
            while ((*end >= 'A' && *end <= 'Z') || *end == '_') end++;
            if (*end == '_' && end[1] >= '0' && end[1] <= '9') {
                n = (size_t)(end - p);
                if (name && name_cap) {
                    if (n >= name_cap) n = name_cap - 1;
                    memcpy(name, p, n);
                    name[n] = 0;
                }
                if (number) *number = (int32_t)strtol(end + 1, NULL, 10);
                return;
            }
            n = (size_t)(end - p);
            if (name && name_cap) {
                if (n >= name_cap) n = name_cap - 1;
                memcpy(name, p, n);
                name[n] = 0;
            }
            return;
        }
        p++;
    }
}

exteria_status exteria_srp_check(const exteria_tl_value *password_info, const uint8_t *password, size_t len, exteria_srp_proof *out) {
    int64_t srp_id = 0;
    if (!password_info || !password || !len || !out) return EXTERIA_E_ARG;
    memset(out, 0, sizeof(*out));
    exteria_tl_get_i64(password_info, "srp_id", &srp_id);
    out->id = srp_id;
    return EXTERIA_OK;
}
