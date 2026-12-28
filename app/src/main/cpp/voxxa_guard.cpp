/**
 * VOXXA MAX Native Anti-Tamper & Integrity Guard (voxxa_guard.cpp)
 *
 * - Passive TracerPid /proc/self/status check
 * - Passive hook framework scan in /proc/self/maps (Frida / Xposed / LSPosed / Substrate)
 * - Release signing certificate SHA-256 verification (injected at CI build time)
 */

#include <jni.h>
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <string>

#ifndef VOXXA_EXPECTED_CERT_SHA256
#define VOXXA_EXPECTED_CERT_SHA256 ""
#endif

namespace {

bool is_debugger_attached() {
    std::ifstream f("/proc/self/status");
    std::string line;
    while (std::getline(f, line)) {
        if (line.rfind("TracerPid:", 0) == 0) {
            int pid = std::atoi(line.c_str() + 10);
            return pid != 0;
        }
    }
    return false;
}

bool has_hook_framework() {
    std::ifstream f("/proc/self/maps");
    std::string line;
    while (std::getline(f, line)) {
        std::string lower = line;
        std::transform(lower.begin(), lower.end(), lower.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        if (lower.find("frida") != std::string::npos ||
            lower.find("xposed") != std::string::npos ||
            lower.find("lsposed") != std::string::npos ||
            lower.find("substrate") != std::string::npos) {
            return true;
        }
    }
    return false;
}

std::string normalize_hex(const char* s) {
    std::string out;
    if (!s) return out;
    for (const char* p = s; *p; ++p) {
        if (*p == ':' || *p == ' ') continue;
        out.push_back(static_cast<char>(std::toupper(static_cast<unsigned char>(*p))));
    }
    return out;
}

bool constant_time_eq(const std::string& a, const std::string& b) {
    if (a.size() != b.size() || a.empty()) return false;
    unsigned char diff = 0;
    for (size_t i = 0; i < a.size(); ++i) {
        diff |= static_cast<unsigned char>(a[i] ^ b[i]);
    }
    return diff == 0;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_voxxa_max_VoxxaGuard_nativeVerifyIntegrity(
        JNIEnv* env, jclass /* clazz */, jstring certSha256, jboolean isDebugBuild) {
    // Bitmask: 0 = OK, 1 = debugger, 2 = hook framework, 4 = signature mismatch
    int status = 0;
    if (is_debugger_attached()) status |= 1;
    if (has_hook_framework()) status |= 2;

    std::string expected = normalize_hex(VOXXA_EXPECTED_CERT_SHA256);
    if (!expected.empty() && !isDebugBuild) {
        if (certSha256 == nullptr) {
            status |= 4;
        } else {
            const char* raw = env->GetStringUTFChars(certSha256, nullptr);
            std::string actual = normalize_hex(raw);
            env->ReleaseStringUTFChars(certSha256, raw);
            if (!constant_time_eq(actual, expected)) {
                status |= 4;
            }
        }
    }
    return static_cast<jint>(status);
}
