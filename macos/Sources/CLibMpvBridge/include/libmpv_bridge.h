#ifndef LIBMPV_BRIDGE_H
#define LIBMPV_BRIDGE_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef void (*qb_mpv_render_update_cb)(void *cb_ctx);

/* Dynamic loader: returns 1 on success, 0 on failure */
int qb_mpv_load(const char *custom_dylib_path);
int qb_mpv_is_loaded(void);
const char *qb_mpv_loaded_path(void);
const char *qb_mpv_last_error(void);

/* Core libmpv lifecycle */
void *qb_mpv_create(void);
int qb_mpv_initialize(void *ctx);
void qb_mpv_terminate_destroy(void *ctx);

/* Options & properties */
int qb_mpv_set_option_string(void *ctx, const char *name, const char *data);
int qb_mpv_set_property_string(void *ctx, const char *name, const char *data);
int qb_mpv_set_property_double(void *ctx, const char *name, double value);
int qb_mpv_set_property_flag(void *ctx, const char *name, int flag);

int qb_mpv_get_property_double(void *ctx, const char *name, double *out_val);
int qb_mpv_get_property_int64(void *ctx, const char *name, int64_t *out_val);
int qb_mpv_get_property_flag(void *ctx, const char *name, int *out_val);
char *qb_mpv_get_property_string(void *ctx, const char *name);
void qb_mpv_free(void *ptr);

/* Commands (NULL-terminated argv) */
int qb_mpv_command(void *ctx, int async_call, const char *const *args);
const char *qb_mpv_error_string(int err);

/* OpenGL Render API (vo=libmpv + CAOpenGLLayer on Apple Silicon / macOS) */
int qb_mpv_render_context_create_gl(void *mpv_ctx, void **out_render_ctx);
void qb_mpv_render_context_set_update_cb(void *render_ctx, qb_mpv_render_update_cb cb, void *cb_ctx);
uint64_t qb_mpv_render_context_update(void *render_ctx);
int qb_mpv_render_gl(void *render_ctx, int fbo, int width, int height, int flip_y);
void qb_mpv_render_context_report_swap(void *render_ctx);
void qb_mpv_render_context_free(void *render_ctx);

#ifdef __cplusplus
}
#endif

#endif /* LIBMPV_BRIDGE_H */
