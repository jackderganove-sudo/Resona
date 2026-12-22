// Resona karaoke: keeps the calling thread (and the threads it starts) on given CPU cores.
#include <jni.h>
#include <sched.h>

extern "C" JNIEXPORT jboolean JNICALL
Java_moe_rukamori_archivetune_resona_karaoke_KaraokeCpu_pinThread(JNIEnv *env, jobject, jintArray cores) {
    cpu_set_t set;
    CPU_ZERO(&set);
    const jsize count = env->GetArrayLength(cores);
    jint *values = env->GetIntArrayElements(cores, nullptr);
    if (values == nullptr) return JNI_FALSE;
    for (jsize i = 0; i < count; i++) {
        if (values[i] >= 0 && values[i] < CPU_SETSIZE) CPU_SET(values[i], &set);
    }
    env->ReleaseIntArrayElements(cores, values, JNI_ABORT);
    return sched_setaffinity(0, sizeof(set), &set) == 0 ? JNI_TRUE : JNI_FALSE;
}
