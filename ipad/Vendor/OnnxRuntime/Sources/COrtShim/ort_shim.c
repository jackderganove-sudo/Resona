#include "ort_shim.h"

#include <onnxruntime/onnxruntime_c_api.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

struct ort_shim_session {
    const OrtApi *api;
    OrtEnv *env;
    OrtSession *session;
    OrtMemoryInfo *memory;
    char *input_name;
    char *output_name;
};

static const OrtApi *shim_api(void) {
    const OrtApiBase *base = OrtGetApiBase();
    return base ? base->GetApi(ORT_API_VERSION) : NULL;
}

/// 1 (and the message in `error`) if `status` is an error, else 0.
static int shim_failed(const OrtApi *api, OrtStatus *status, char *error, size_t error_length) {
    if (status == NULL) return 0;
    if (error != NULL && error_length > 0) {
        snprintf(error, error_length, "%s", api->GetErrorMessage(status));
    }
    api->ReleaseStatus(status);
    return 1;
}

static char *shim_take_name(const OrtApi *api, OrtAllocator *allocator, char *name) {
    char *copy = NULL;
    if (name != NULL) {
        size_t length = strlen(name) + 1;
        copy = malloc(length);
        if (copy != NULL) memcpy(copy, name, length);
        OrtStatus *status = api->AllocatorFree(allocator, name);
        if (status != NULL) api->ReleaseStatus(status);
    }
    return copy;
}

const char *ort_shim_version(void) {
    const OrtApiBase *base = OrtGetApiBase();
    return base ? base->GetVersionString() : "";
}

void ort_shim_destroy(ort_shim_session *session) {
    if (session == NULL) return;
    const OrtApi *api = session->api;
    if (api != NULL) {
        if (session->memory != NULL) api->ReleaseMemoryInfo(session->memory);
        if (session->session != NULL) api->ReleaseSession(session->session);
        if (session->env != NULL) api->ReleaseEnv(session->env);
    }
    free(session->input_name);
    free(session->output_name);
    free(session);
}

ort_shim_session *ort_shim_create(const char *model_path, int threads, char *error, size_t error_length) {
    const OrtApi *api = shim_api();
    OrtSessionOptions *options = NULL;
    OrtAllocator *allocator = NULL;
    char *name = NULL;
    ort_shim_session *session = NULL;

    if (api == NULL) {
        snprintf(error, error_length, "ONNX Runtime C API %d not available", ORT_API_VERSION);
        return NULL;
    }
    session = calloc(1, sizeof(ort_shim_session));
    if (session == NULL) {
        snprintf(error, error_length, "out of memory");
        return NULL;
    }
    session->api = api;

    if (shim_failed(api, api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "resona", &session->env), error, error_length)) goto fail;
    if (shim_failed(api, api->CreateSessionOptions(&options), error, error_length)) goto fail;
    if (shim_failed(api, api->SetIntraOpNumThreads(options, threads), error, error_length)) goto fail;
    if (shim_failed(api, api->CreateSession(session->env, model_path, options, &session->session), error, error_length)) goto fail;
    api->ReleaseSessionOptions(options);
    options = NULL;

    if (shim_failed(api, api->GetAllocatorWithDefaultOptions(&allocator), error, error_length)) goto fail;
    if (shim_failed(api, api->SessionGetInputName(session->session, 0, allocator, &name), error, error_length)) goto fail;
    session->input_name = shim_take_name(api, allocator, name);
    name = NULL;
    if (shim_failed(api, api->SessionGetOutputName(session->session, 0, allocator, &name), error, error_length)) goto fail;
    session->output_name = shim_take_name(api, allocator, name);
    name = NULL;
    if (session->input_name == NULL || session->output_name == NULL) {
        snprintf(error, error_length, "model without input or output name");
        goto fail;
    }
    if (shim_failed(api, api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &session->memory), error, error_length)) goto fail;
    return session;

fail:
    if (options != NULL) api->ReleaseSessionOptions(options);
    ort_shim_destroy(session);
    return NULL;
}

int ort_shim_run(ort_shim_session *session, const float *input, int64_t length,
                 float **output, int64_t *frames, int64_t *vocabulary,
                 char *error, size_t error_length) {
    const OrtApi *api = session->api;
    OrtValue *tensor = NULL;
    OrtValue *result = NULL;
    OrtTensorTypeAndShapeInfo *info = NULL;
    int64_t shape[2];
    int64_t dims[3];
    size_t dim_count = 0;
    float *data = NULL;
    size_t count = 0;
    const char *input_names[1];
    const char *output_names[1];
    const OrtValue *inputs[1];
    int rc = 1;

    *output = NULL;
    *frames = 0;
    *vocabulary = 0;
    shape[0] = 1;
    shape[1] = length;
    input_names[0] = session->input_name;
    output_names[0] = session->output_name;

    // The tensor only borrows `input`; it is released before returning.
    if (shim_failed(api, api->CreateTensorWithDataAsOrtValue(session->memory, (void *)input,
                                                             (size_t)length * sizeof(float), shape, 2,
                                                             ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tensor),
                    error, error_length)) goto done;
    inputs[0] = tensor;
    if (shim_failed(api, api->Run(session->session, NULL, input_names, inputs, 1, output_names, 1, &result),
                    error, error_length)) goto done;
    if (shim_failed(api, api->GetTensorTypeAndShape(result, &info), error, error_length)) goto done;
    if (shim_failed(api, api->GetDimensionsCount(info, &dim_count), error, error_length)) goto done;
    if (dim_count != 3) {
        snprintf(error, error_length, "unexpected output rank %zu", dim_count);
        goto done;
    }
    if (shim_failed(api, api->GetDimensions(info, dims, 3), error, error_length)) goto done;
    if (dims[1] < 0 || dims[2] <= 0) {
        snprintf(error, error_length, "unexpected output shape");
        goto done;
    }
    if (shim_failed(api, api->GetTensorMutableData(result, (void **)&data), error, error_length)) goto done;
    count = (size_t)dims[1] * (size_t)dims[2];
    *output = malloc(count > 0 ? count * sizeof(float) : sizeof(float));
    if (*output == NULL) {
        snprintf(error, error_length, "out of memory");
        goto done;
    }
    if (count > 0) memcpy(*output, data, count * sizeof(float));
    *frames = dims[1];
    *vocabulary = dims[2];
    rc = 0;

done:
    if (info != NULL) api->ReleaseTensorTypeAndShapeInfo(info);
    if (result != NULL) api->ReleaseValue(result);
    if (tensor != NULL) api->ReleaseValue(tensor);
    return rc;
}

void ort_shim_free(float *output) {
    free(output);
}
