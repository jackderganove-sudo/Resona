// Minimal C wrapper around the ONNX Runtime C API: one CPU session with one
// float input [1, n] and one float output [1, frames, vocabulary].
#ifndef ORT_SHIM_H
#define ORT_SHIM_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ort_shim_session ort_shim_session;

/// NULL on failure; the message is written to `error`.
ort_shim_session *ort_shim_create(const char *model_path, int threads, char *error, size_t error_length);

/// 0 on success. `*output` (frames × vocabulary floats) is freed with ort_shim_free.
int ort_shim_run(ort_shim_session *session, const float *input, int64_t length,
                 float **output, int64_t *frames, int64_t *vocabulary,
                 char *error, size_t error_length);

void ort_shim_free(float *output);
void ort_shim_destroy(ort_shim_session *session);

/// Version string of the linked runtime, e.g. "1.31.1".
const char *ort_shim_version(void);

#ifdef __cplusplus
}
#endif

#endif
