#include <jni.h>
#include <cstdint>

// Independent low-level fingerprint for cross-checking Java's own state serialization.
// This library does not access Minecraft objects, threads, class loaders, or foreign MOD state.
extern "C" JNIEXPORT jlong JNICALL
Java_net_teramods_alicemod_sovereign_aegis_SovereignAegisNative_nativeFingerprint(
        JNIEnv* env, jclass, jbyteArray input) {
    if (input == nullptr) return 0;
    const jsize length = env->GetArrayLength(input);
    if (length < 0 || length > 1024 * 1024) return 0;
    jbyte* bytes = env->GetByteArrayElements(input, nullptr);
    if (bytes == nullptr) return 0;
    uint64_t hash = UINT64_C(0xcbf29ce484222325);
    for (jsize i = 0; i < length; ++i) {
        hash ^= static_cast<uint8_t>(bytes[i]);
        hash *= UINT64_C(0x100000001b3);
    }
    env->ReleaseByteArrayElements(input, bytes, JNI_ABORT);
    return static_cast<jlong>(hash);
}
