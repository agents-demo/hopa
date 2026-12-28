# HOPA AndroidWorld with CUDA-Offloaded Hybrid

Runs the real `com.hopa.android` APK (no `awbridge`) on AndroidWorld emulators with the ladder:

```text
Anchor (on-device APK) -> Hybrid: mmBERT + Holo-3.1-4B (Linux CUDA host) -> Remote: DeepSeek (HTTPS)
```

Real phone builds remain untouched: when `hybridMmbertUrl` and `hybridVlmUrl` are empty, HOPA uses on-device JNI (`PackedMmBertScorer` + `LlamaVlmEngine`).

## 1. Clone

```bash
git clone -b dev/benchmark https://github.com/agents-demo/hopa.git hopa_dev
cd hopa_dev
```

## 2. Install Android CLI Tools & Emulator (Linux)

Download the official command-line tools from [developer.android.com/studio](https://developer.android.com/studio#downloads) and install the SDK packages, NDK, and AVD:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
mkdir -p "$ANDROID_HOME/cmdline-tools"

curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux_latest.zip -o /tmp/cmdtools.zip
unzip -q /tmp/cmdtools.zip -d /tmp/cmdtools_tmp
mv /tmp/cmdtools_tmp/cmdline-tools "$ANDROID_HOME/cmdline-tools/latest"
rm -rf /tmp/cmdtools.zip /tmp/cmdtools_tmp

export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

yes | sdkmanager --licenses
sdkmanager \
  "platform-tools" \
  "emulator" \
  "build-tools;35.0.0" \
  "platforms;android-33" \
  "platforms;android-35" \
  "ndk;27.2.12479018" \
  "system-images;android-33;google_apis;x86_64"

# Create the AndroidWorld AVD (note: give it >= 8 GB RAM and 10 GB+ data)
avdmanager create avd -n AndroidWorldAvd \
  -k "system-images;android-33;google_apis;x86_64" \
  -d pixel_6

# Start the emulator (KVM recommended for speed)
emulator -avd AndroidWorldAvd \
  -memory 8192 -cores 4 \
  -no-window -no-audio -no-boot-anim -no-snapshot-save \
  -gpu swiftshader_indirect \
  -port 5554 -grpc 8554 &

adb -s emulator-5554 wait-for-device
```

## 3. Build CUDA `llama-server` (VLM) and `scorer_server` (mmBERT)

```bash
# CUDA llama-server for Holo-3.1-4B-q4_k_m.gguf + Holo-3.1-4B-q8_0.mmproj
cmake -B /tmp/llama-cuda/build -S /path/to/llama.cpp -DGGML_CUDA=ON -DLLAMA_BUILD_SERVER=ON
cmake --build /tmp/llama-cuda/build --target llama-server -j$(nproc)

# Start VLM server (supports 4 parallel emulators)
/tmp/llama-cuda/build/bin/llama-server \
  -m /path/to/models/Holo-3.1-4B-q4_k_m.gguf \
  --mmproj /path/to/models/Holo-3.1-4B-q8_0.mmproj \
  -ngl 99 -c 8192 --parallel 4 --host 127.0.0.1 --port 8080 &

# Start mmBERT packed scorer HTTP wrapper
python3 tools/cuda_hybrid/mmbert_http_server.py \
  --server /path/to/scorer_server \
  --model /path/to/models/c1_last_f32.gguf \
  --threads 8 --host 127.0.0.1 --port 8081 &
```

## 4. Build & Install HOPA Debug APK

```bash
cd apps/android
./gradlew :app:assembleDebug -Phopa.abi=x86_64 -Phopa.x86Avx2=true -Phopa.ndk=27.2.12479018
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
cd ../..
```

## 5. Configure `.env` (gitignored)

```env
HOPA_MODEL_PROVIDER=deepseek
HOPA_MODEL_BASE_URL=https://api.deepseek.com
HOPA_MODEL_NAME=deepseek-flash
HOPA_MODEL_API_KEY=<YOUR_KEY>

# Optional: CUDA-offloaded Hybrid endpoints (for Linux/PC eval via `adb reverse`).
# Leave empty on real phones to use on-device JNI PackedMmBertScorer + LlamaVlmEngine.
HOPA_HYBRID_MMBERT_URL=http://127.0.0.1:8081
HOPA_HYBRID_VLM_URL=http://127.0.0.1:8080
HOPA_HYBRID_VLM_MODEL=Holo-3.1-4B
HOPA_HYBRID_MMBERT_MODEL_PATH=/path/to/models/c1_last_f32.gguf
HOPA_HYBRID_VLM_MODEL_PATH=/path/to/models/Holo-3.1-4B-q4_k_m.gguf
HOPA_HYBRID_VLM_MMPROJ_PATH=/path/to/models/Holo-3.1-4B-q8_0.mmproj
```

## 6. Run AndroidWorld (1 or 4 parallel emulators)

```bash
# Single emulator — smoke check 5 tasks:
/path/to/android_world/.venv/bin/python tools/cuda_hybrid/run_hopa_aw.py \
  --android-world /path/to/android_world \
  --port 5554 \
  --tasks ContactsNewContactDraft,ExpenseAddSingle,SystemBrightnessMax,SimpleCalendarAddOneEvent,MarkorCreateNote \
  --out build/hopa_cuda_slice5.results.jsonl

# Full 116 tasks sharded across 4 emulators (5554, 5556, 5558, 5560):
for i in 0 1 2 3; do
  PORT=$((5554 + i * 2))
  /path/to/android_world/.venv/bin/python tools/cuda_hybrid/run_hopa_aw.py \
    --android-world /path/to/android_world \
    --port "$PORT" --all --shard "$i/4" \
    --out "build/hopa_cuda_full116_s${i}.results.jsonl" &
done
wait
```
