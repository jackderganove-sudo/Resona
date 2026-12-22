// Resona karaoke: runs the vocal separation network with ncnn (much faster on phones than
// ONNX Runtime, which has no Winograd convolutions).
#include <android/asset_manager_jni.h>
#include <jni.h>
#include <sched.h>

#include <cstring>
#include <string>
#include <vector>

#include "layer.h"
#include "layer_type.h"
#include "net.h"

namespace {

// Applies a dense layer along the width of every channel; ncnn's Gemm itself only takes 2D blobs.
class WLinear : public ncnn::Layer {
public:
    WLinear() : gemm(ncnn::create_layer(ncnn::LayerType::Gemm)) { one_blob_only = true; }
    ~WLinear() override { delete gemm; }

    int load_param(const ncnn::ParamDict &pd) override { return gemm->load_param(pd); }
    int load_model(const ncnn::ModelBin &mb) override { return gemm->load_model(mb); }
    int create_pipeline(const ncnn::Option &opt) override { return gemm->create_pipeline(plain(opt)); }
    int destroy_pipeline(const ncnn::Option &opt) override { return gemm->destroy_pipeline(plain(opt)); }

    int forward(const ncnn::Mat &bottom, ncnn::Mat &top, const ncnn::Option &opt) const override {
        ncnn::Option inner = plain(opt);
        inner.blob_allocator = opt.workspace_allocator;
        for (int q = 0; q < bottom.c; q++) {
            std::vector<ncnn::Mat> in(1), out(1);
            in[0] = bottom.channel(q);
            if (const int result = gemm->forward(in, out, inner)) return result;
            if (q == 0) {
                top.create(out[0].w, out[0].h, bottom.c, 4u, opt.blob_allocator);
                if (top.empty()) return -100;
            }
            memcpy(top.channel(q), out[0], sizeof(float) * out[0].w * out[0].h);
        }
        return 0;
    }

private:
    // Plain 32-bit floats inside: the blobs arrive unpacked.
    static ncnn::Option plain(const ncnn::Option &opt) {
        ncnn::Option result = opt;
        result.use_packing_layout = false;
        result.use_fp16_packed = result.use_fp16_storage = result.use_fp16_arithmetic = false;
        result.use_bf16_packed = result.use_bf16_storage = false;
        return result;
    }

    ncnn::Layer *gemm;
};

DEFINE_LAYER_CREATOR(WLinear)

constexpr int kChannels = 4;

}  // namespace

#define KARAOKE_JNI(type, owner, name) \
    extern "C" JNIEXPORT type JNICALL Java_moe_rukamori_archivetune_resona_karaoke_##owner##_##name

KARAOKE_JNI(jlong, NcnnVocalNetwork, create)(JNIEnv *env, jobject, jobject assets, jstring name, jint threads) {
    auto *net = new ncnn::Net();
    net->opt.num_threads = threads;
    net->opt.use_vulkan_compute = false;
    // Between two layers the threads wait awake for a moment: falling asleep each time made them slower
    // than one. 1 ms is as fast as the default of 20 and lets them rest between two pieces.
    net->opt.openmp_blocktime = 1;
    net->register_custom_layer("WLinear", WLinear_layer_creator);
    AAssetManager *manager = AAssetManager_fromJava(env, assets);
    const char *chars = env->GetStringUTFChars(name, nullptr);
    const std::string base(chars);
    env->ReleaseStringUTFChars(name, chars);
    if (net->load_param(manager, (base + ".param").c_str()) || net->load_model(manager, (base + ".bin").c_str())) {
        delete net;
        return 0;
    }
    return reinterpret_cast<jlong>(net);
}

KARAOKE_JNI(jboolean, NcnnVocalNetwork, infer)
(JNIEnv *env, jobject, jlong handle, jfloatArray input, jfloatArray output, jint bins, jint frames) {
    auto *net = reinterpret_cast<ncnn::Net *>(handle);
    const jsize plane = bins * frames;
    ncnn::Mat in(frames, bins, kChannels);
    if (in.empty()) return JNI_FALSE;
    for (int q = 0; q < kChannels; q++) env->GetFloatArrayRegion(input, q * plane, plane, in.channel(q));
    ncnn::Mat out;
    {
        ncnn::Extractor extractor = net->create_extractor();
        if (extractor.input("in0", in) || extractor.extract("out0", out)) return JNI_FALSE;
    }
    if (out.w != frames || out.h != bins || out.c != kChannels || out.elempack != 1) return JNI_FALSE;
    for (int q = 0; q < kChannels; q++) env->SetFloatArrayRegion(output, q * plane, plane, out.channel(q));
    return JNI_TRUE;
}

KARAOKE_JNI(void, NcnnVocalNetwork, destroy)(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<ncnn::Net *>(handle);
}

// Keeps the calling thread (and the threads it starts) on the given cores.
KARAOKE_JNI(jboolean, KaraokeCpu, pinThread)(JNIEnv *env, jobject, jintArray cores) {
    cpu_set_t set;
    CPU_ZERO(&set);
    std::vector<jint> values(env->GetArrayLength(cores));
    env->GetIntArrayRegion(cores, 0, static_cast<jsize>(values.size()), values.data());
    for (const jint core : values) {
        if (core >= 0 && core < CPU_SETSIZE) CPU_SET(core, &set);
    }
    return sched_setaffinity(0, sizeof(set), &set) == 0 ? JNI_TRUE : JNI_FALSE;
}
