// SPDX-License-Identifier: GPL-3.0-or-later
// MicMask Formant-Preserving Pitch Shifter (JNI bridge for Signalsmith Stretch, MIT)
// Uses header-only Signalsmith Stretch + Signalsmith Linear cloned by GitHub Actions.
#include <jni.h>

#include <algorithm>
#include <cmath>
#include <memory>
#include <vector>

#include "signalsmith-stretch.h"

namespace {

struct FormantHandle {
  signalsmith::stretch::SignalsmithStretch<float> stretch;
  int sampleRate = 48000;
  std::vector<float> in;
  std::vector<float> out;
  float lastPitch = 1.0f;
  float lastFormant = 1.0f;
  float lastBaseHz = 0.0f;
  float lastTonalityHz = 7500.0f;
  bool configured = false;
};

inline float clampf(float v, float lo, float hi) {
  return v < lo ? lo : (v > hi ? hi : v);
}

inline void applyParams(FormantHandle* h, float pitchRatio, float formantFactor,
                        float formantBaseHz, float tonalityHz) {
  const float p = clampf(pitchRatio, 0.25f, 4.0f);
  const float f = clampf(formantFactor, 0.5f, 2.0f);
  const float base = clampf(formantBaseHz, 0.0f, 600.0f);
  const float ton = clampf(tonalityHz, 0.0f, h->sampleRate * 0.45f);

  if (h->configured &&
      std::fabs(p - h->lastPitch) < 1e-4f &&
      std::fabs(f - h->lastFormant) < 1e-4f &&
      std::fabs(base - h->lastBaseHz) < 0.5f &&
      std::fabs(ton - h->lastTonalityHz) < 10.0f) {
    return;
  }

  h->lastPitch = p;
  h->lastFormant = f;
  h->lastBaseHz = base;
  h->lastTonalityHz = ton;
  h->configured = true;

  const float sr = static_cast<float>(h->sampleRate);
  h->stretch.setTransposeFactor(p, ton / sr);
  h->stretch.setFormantFactor(f, /*compensatePitch=*/true);
  h->stretch.setFormantBase(base > 0.0f ? (base / sr) : 0.0f);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_taocrypt_micmask_inject_FormantNative_nCreate(JNIEnv*, jclass, jint sampleRate) {
  const int sr = sampleRate > 8000 ? static_cast<int>(sampleRate) : 48000;
  // Power-of-2 block for fastest FFT on ARM (MT6769):
  // At 48 kHz: block=2048 (42.7 ms), interval=512 (10.7 ms), splitComputation=true (~53 ms core latency)
  const int block = (sr >= 40000) ? 2048 : 1024;
  const int interval = block / 4;

  auto* h = new (std::nothrow) FormantHandle();
  if (!h) return 0;
  h->sampleRate = sr;
  h->stretch.configure(1, block, interval, /*splitComputation=*/true);
  applyParams(h, 1.0f, 1.0f, 0.0f, 7500.0f);
  return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL
Java_com_taocrypt_micmask_inject_FormantNative_nConfigure(JNIEnv*, jclass, jlong handle,
                                                          jfloat pitchRatio,
                                                          jfloat formantFactor,
                                                          jfloat formantBaseHz,
                                                          jfloat tonalityHz) {
  auto* h = reinterpret_cast<FormantHandle*>(handle);
  if (!h) return;
  applyParams(h, pitchRatio, formantFactor, formantBaseHz, tonalityHz);
}

JNIEXPORT void JNICALL
Java_com_taocrypt_micmask_inject_FormantNative_nProcess(JNIEnv* env, jclass, jlong handle,
                                                        jfloatArray jIn, jfloatArray jOut,
                                                        jint count) {
  auto* h = reinterpret_cast<FormantHandle*>(handle);
  if (!h || count <= 0 || !jIn || !jOut) return;
  const int n = static_cast<int>(count);
  if (env->GetArrayLength(jIn) < n || env->GetArrayLength(jOut) < n) return;

  if (static_cast<int>(h->in.size()) < n) {
    h->in.resize(n);
    h->out.resize(n);
  }
  env->GetFloatArrayRegion(jIn, 0, n, h->in.data());

  float* inPtr[1] = {h->in.data()};
  float* outPtr[1] = {h->out.data()};
  h->stretch.process(inPtr, n, outPtr, n);

  for (int i = 0; i < n; ++i) {
    float y = h->out[i];
    if (!std::isfinite(y)) y = 0.0f;
    else if (y > 0.98f) y = 0.98f;
    else if (y < -0.98f) y = -0.98f;
    h->out[i] = y;
  }
  env->SetFloatArrayRegion(jOut, 0, n, h->out.data());
}

JNIEXPORT void JNICALL
Java_com_taocrypt_micmask_inject_FormantNative_nReset(JNIEnv*, jclass, jlong handle) {
  auto* h = reinterpret_cast<FormantHandle*>(handle);
  if (!h) return;
  h->stretch.reset();
}

JNIEXPORT void JNICALL
Java_com_taocrypt_micmask_inject_FormantNative_nFree(JNIEnv*, jclass, jlong handle) {
  delete reinterpret_cast<FormantHandle*>(handle);
}

}  // extern "C"
