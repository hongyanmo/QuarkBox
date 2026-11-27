#define GL_SILENCE_DEPRECATION 1

#include "libmpv_bridge.h"

#include <CoreFoundation/CoreFoundation.h>
#include <dlfcn.h>
#include <limits.h>
#include <mach-o/dyld.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>

/* Exact ABI constants from mpv/client.h and mpv/render.h */
enum {
    QB_MPV_FORMAT_STRING = 1,
    QB_MPV_FORMAT_FLAG = 3,
    QB_MPV_FORMAT_INT64 = 4,
    QB_MPV_FORMAT_DOUBLE = 5
};

enum {
    QB_MPV_RENDER_PARAM_INVALID = 0,
    QB_MPV_RENDER_PARAM_API_TYPE = 1,
    QB_MPV_RENDER_PARAM_OPENGL_INIT_PARAMS = 2,
    QB_MPV_RENDER_PARAM_OPENGL_FBO = 3,
    QB_MPV_RENDER_PARAM_FLIP_Y = 4,
    QB_MPV_RENDER_PARAM_DEPTH = 5
};

typedef struct {
    int type;
    void *data;
} qb_mpv_render_param;

typedef struct {
    void *(*get_proc_address)(void *ctx, const char *name);
    void *get_proc_address_ctx;
} qb_mpv_opengl_init_params;

typedef struct {
    int fbo;
    int w;
    int h;
    int internal_format;
} qb_mpv_opengl_fbo;

/* Function pointer types matching libmpv ABI */
typedef void *(*fn_mpv_create)(void);
typedef int (*fn_mpv_initialize)(void *);
typedef void (*fn_mpv_terminate_destroy)(void *);
typedef int (*fn_mpv_set_option_string)(void *, const char *, const char *);
typedef int (*fn_mpv_set_property_string)(void *, const char *, const char *);
typedef int (*fn_mpv_set_property)(void *, const char *, int, void *);
typedef int (*fn_mpv_get_property)(void *, const char *, int, void *);
typedef char *(*fn_mpv_get_property_string)(void *, const char *);
typedef void (*fn_mpv_free)(void *);
typedef int (*fn_mpv_command)(void *, const char **);
typedef int (*fn_mpv_command_async)(void *, uint64_t, const char **);
typedef const char *(*fn_mpv_error_string)(int);

typedef int (*fn_mpv_render_context_create)(void **, void *, qb_mpv_render_param *);
typedef void (*fn_mpv_render_context_set_update_callback)(void *, qb_mpv_render_update_cb, void *);
typedef uint64_t (*fn_mpv_render_context_update)(void *);
typedef int (*fn_mpv_render_context_render)(void *, qb_mpv_render_param *);
typedef void (*fn_mpv_render_context_report_swap)(void *);
typedef void (*fn_mpv_render_context_free)(void *);

static void *g_lib = NULL;
static char g_loaded_path[PATH_MAX] = {0};
static char g_last_error[512] = {0};

static fn_mpv_create p_mpv_create = NULL;
static fn_mpv_initialize p_mpv_initialize = NULL;
static fn_mpv_terminate_destroy p_mpv_terminate_destroy = NULL;
static fn_mpv_set_option_string p_mpv_set_option_string = NULL;
static fn_mpv_set_property_string p_mpv_set_property_string = NULL;
static fn_mpv_set_property p_mpv_set_property = NULL;
static fn_mpv_get_property p_mpv_get_property = NULL;
static fn_mpv_get_property_string p_mpv_get_property_string = NULL;
static fn_mpv_free p_mpv_free = NULL;
static fn_mpv_command p_mpv_command = NULL;
static fn_mpv_command_async p_mpv_command_async = NULL;
static fn_mpv_error_string p_mpv_error_string = NULL;

static fn_mpv_render_context_create p_render_create = NULL;
static fn_mpv_render_context_set_update_callback p_render_set_cb = NULL;
static fn_mpv_render_context_update p_render_update = NULL;
static fn_mpv_render_context_render p_render_render = NULL;
static fn_mpv_render_context_report_swap p_render_report_swap = NULL;
static fn_mpv_render_context_free p_render_free = NULL;

static void set_error(const char *msg) {
    if (!msg) msg = "unknown error";
    snprintf(g_last_error, sizeof(g_last_error), "%s", msg);
}

static int try_open_path(const char *path) {
    if (!path || path[0] == '\0') return 0;
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) {
        const char *err = dlerror();
        if (err) set_error(err);
        return 0;
    }

    p_mpv_create = (fn_mpv_create)dlsym(h, "mpv_create");
    p_mpv_initialize = (fn_mpv_initialize)dlsym(h, "mpv_initialize");
    p_mpv_terminate_destroy = (fn_mpv_terminate_destroy)dlsym(h, "mpv_terminate_destroy");
    p_mpv_set_option_string = (fn_mpv_set_option_string)dlsym(h, "mpv_set_option_string");
    p_mpv_set_property_string = (fn_mpv_set_property_string)dlsym(h, "mpv_set_property_string");
    p_mpv_set_property = (fn_mpv_set_property)dlsym(h, "mpv_set_property");
    p_mpv_get_property = (fn_mpv_get_property)dlsym(h, "mpv_get_property");
    p_mpv_get_property_string = (fn_mpv_get_property_string)dlsym(h, "mpv_get_property_string");
    p_mpv_free = (fn_mpv_free)dlsym(h, "mpv_free");
    p_mpv_command = (fn_mpv_command)dlsym(h, "mpv_command");
    p_mpv_command_async = (fn_mpv_command_async)dlsym(h, "mpv_command_async");
    p_mpv_error_string = (fn_mpv_error_string)dlsym(h, "mpv_error_string");

    p_render_create = (fn_mpv_render_context_create)dlsym(h, "mpv_render_context_create");
    p_render_set_cb = (fn_mpv_render_context_set_update_callback)dlsym(h, "mpv_render_context_set_update_callback");
    p_render_update = (fn_mpv_render_context_update)dlsym(h, "mpv_render_context_update");
    p_render_render = (fn_mpv_render_context_render)dlsym(h, "mpv_render_context_render");
    p_render_report_swap = (fn_mpv_render_context_report_swap)dlsym(h, "mpv_render_context_report_swap");
    p_render_free = (fn_mpv_render_context_free)dlsym(h, "mpv_render_context_free");

    if (!p_mpv_create || !p_mpv_initialize || !p_mpv_command || !p_render_create || !p_render_render) {
        set_error("libmpv missing required symbols");
        dlclose(h);
        return 0;
    }

    g_lib = h;
    snprintf(g_loaded_path, sizeof(g_loaded_path), "%s", path);
    g_last_error[0] = '\0';
    return 1;
}

int qb_mpv_load(const char *custom_dylib_path) {
    if (g_lib) return 1;

    if (custom_dylib_path && try_open_path(custom_dylib_path)) return 1;

    const char *env_path = getenv("MPV_DYLIB_PATH");
    if (env_path && try_open_path(env_path)) return 1;

    /* Search inside QuarkBox.app/Contents/Frameworks/ relative to executable */
    char exe_buf[PATH_MAX] = {0};
    uint32_t exe_size = sizeof(exe_buf);
    if (_NSGetExecutablePath(exe_buf, &exe_size) == 0) {
        char real_exe[PATH_MAX] = {0};
        const char *base = realpath(exe_buf, real_exe) ? real_exe : exe_buf;
        char dir[PATH_MAX] = {0};
        snprintf(dir, sizeof(dir), "%s", base);
        char *slash = strrchr(dir, '/');
        if (slash) {
            *slash = '\0';
            char cand[PATH_MAX];
            snprintf(cand, sizeof(cand), "%s/../Frameworks/libmpv.2.dylib", dir);
            if (try_open_path(cand)) return 1;
            snprintf(cand, sizeof(cand), "%s/../Frameworks/libmpv.dylib", dir);
            if (try_open_path(cand)) return 1;
            snprintf(cand, sizeof(cand), "%s/libmpv.2.dylib", dir);
            if (try_open_path(cand)) return 1;
        }
    }

    const char *candidates[] = {
        "/opt/homebrew/lib/libmpv.2.dylib",
        "/opt/homebrew/opt/mpv/lib/libmpv.2.dylib",
        "/opt/homebrew/lib/libmpv.dylib",
        "/usr/local/lib/libmpv.2.dylib",
        "/usr/local/opt/mpv/lib/libmpv.2.dylib",
        "/usr/local/lib/libmpv.dylib",
        "libmpv.2.dylib",
        "libmpv.dylib",
        NULL
    };

    for (int i = 0; candidates[i] != NULL; i++) {
        if (try_open_path(candidates[i])) return 1;
    }

    if (g_last_error[0] == '\0') {
        set_error("未找到 libmpv.2.dylib，请运行 brew install mpv 或使用打包后的 QuarkBox.app");
    }
    return 0;
}

int qb_mpv_is_loaded(void) { return g_lib != NULL ? 1 : 0; }
const char *qb_mpv_loaded_path(void) { return g_loaded_path; }
const char *qb_mpv_last_error(void) { return g_last_error; }

void *qb_mpv_create(void) {
    if (!p_mpv_create) return NULL;
    return p_mpv_create();
}

int qb_mpv_initialize(void *ctx) {
    if (!p_mpv_initialize || !ctx) return -1;
    return p_mpv_initialize(ctx);
}

void qb_mpv_terminate_destroy(void *ctx) {
    if (p_mpv_terminate_destroy && ctx) p_mpv_terminate_destroy(ctx);
}

int qb_mpv_set_option_string(void *ctx, const char *name, const char *data) {
    if (!p_mpv_set_option_string || !ctx) return -1;
    return p_mpv_set_option_string(ctx, name, data);
}

int qb_mpv_set_property_string(void *ctx, const char *name, const char *data) {
    if (!p_mpv_set_property_string || !ctx) return -1;
    return p_mpv_set_property_string(ctx, name, data);
}

int qb_mpv_set_property_double(void *ctx, const char *name, double value) {
    if (!p_mpv_set_property || !ctx) return -1;
    return p_mpv_set_property(ctx, name, QB_MPV_FORMAT_DOUBLE, &value);
}

int qb_mpv_set_property_flag(void *ctx, const char *name, int flag) {
    if (!p_mpv_set_property || !ctx) return -1;
    int v = flag ? 1 : 0;
    return p_mpv_set_property(ctx, name, QB_MPV_FORMAT_FLAG, &v);
}

int qb_mpv_get_property_double(void *ctx, const char *name, double *out_val) {
    if (!p_mpv_get_property || !ctx || !out_val) return -1;
    return p_mpv_get_property(ctx, name, QB_MPV_FORMAT_DOUBLE, out_val);
}

int qb_mpv_get_property_int64(void *ctx, const char *name, int64_t *out_val) {
    if (!p_mpv_get_property || !ctx || !out_val) return -1;
    return p_mpv_get_property(ctx, name, QB_MPV_FORMAT_INT64, out_val);
}

int qb_mpv_get_property_flag(void *ctx, const char *name, int *out_val) {
    if (!p_mpv_get_property || !ctx || !out_val) return -1;
    return p_mpv_get_property(ctx, name, QB_MPV_FORMAT_FLAG, out_val);
}

char *qb_mpv_get_property_string(void *ctx, const char *name) {
    if (!p_mpv_get_property_string || !ctx) return NULL;
    return p_mpv_get_property_string(ctx, name);
}

void qb_mpv_free(void *ptr) {
    if (p_mpv_free && ptr) p_mpv_free(ptr);
}

int qb_mpv_command(void *ctx, int async_call, const char *const *args) {
    if (!ctx || !args) return -1;
    if (async_call && p_mpv_command_async) {
        return p_mpv_command_async(ctx, 0, (const char **)args);
    }
    if (!p_mpv_command) return -1;
    return p_mpv_command(ctx, (const char **)args);
}

const char *qb_mpv_error_string(int err) {
    if (!p_mpv_error_string) return "libmpv error";
    return p_mpv_error_string(err);
}

static void *gl_get_proc_address(void *ctx, const char *name) {
    (void)ctx;
    if (!name) return NULL;
    CFBundleRef bundle = CFBundleGetBundleWithIdentifier(CFSTR("com.apple.opengl"));
    if (!bundle) return NULL;
    CFStringRef sym = CFStringCreateWithCString(kCFAllocatorDefault, name, kCFStringEncodingASCII);
    if (!sym) return NULL;
    void *addr = CFBundleGetFunctionPointerForName(bundle, sym);
    CFRelease(sym);
    return addr;
}

int qb_mpv_render_context_create_gl(void *mpv_ctx, void **out_render_ctx) {
    if (!p_render_create || !mpv_ctx || !out_render_ctx) return -1;
    qb_mpv_opengl_init_params gl_init = {
        .get_proc_address = gl_get_proc_address,
        .get_proc_address_ctx = NULL
    };
    static char api_opengl[] = "opengl";
    qb_mpv_render_param params[] = {
        { QB_MPV_RENDER_PARAM_API_TYPE, api_opengl },
        { QB_MPV_RENDER_PARAM_OPENGL_INIT_PARAMS, &gl_init },
        { QB_MPV_RENDER_PARAM_INVALID, NULL }
    };
    return p_render_create(out_render_ctx, mpv_ctx, params);
}

void qb_mpv_render_context_set_update_cb(void *render_ctx, qb_mpv_render_update_cb cb, void *cb_ctx) {
    if (p_render_set_cb && render_ctx) p_render_set_cb(render_ctx, cb, cb_ctx);
}

uint64_t qb_mpv_render_context_update(void *render_ctx) {
    if (!p_render_update || !render_ctx) return 0;
    return p_render_update(render_ctx);
}

int qb_mpv_render_gl(void *render_ctx, int fbo, int width, int height, int flip_y) {
    if (!p_render_render || !render_ctx) return -1;
    qb_mpv_opengl_fbo gl_fbo = {
        .fbo = fbo,
        .w = width,
        .h = height,
        .internal_format = 0
    };
    int flip = flip_y ? 1 : 0;
    qb_mpv_render_param params[] = {
        { QB_MPV_RENDER_PARAM_OPENGL_FBO, &gl_fbo },
        { QB_MPV_RENDER_PARAM_FLIP_Y, &flip },
        { QB_MPV_RENDER_PARAM_INVALID, NULL }
    };
    return p_render_render(render_ctx, params);
}

void qb_mpv_render_context_report_swap(void *render_ctx) {
    if (p_render_report_swap && render_ctx) p_render_report_swap(render_ctx);
}

void qb_mpv_render_context_free(void *render_ctx) {
    if (p_render_free && render_ctx) p_render_free(render_ctx);
}
