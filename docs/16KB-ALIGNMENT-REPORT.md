# 16 KB ELF Page-Size Alignment Raporu

- **Tarih:** 2026-12-09
- **Branch:** `feat/v9-sprint1-temel`
- **Denetim betiği:** `scripts/check_16kb_alignment.py`
- **Kapsam:** `app/libs/*.aar` altındaki `jni/arm64-v8a/*.so` ve `jni/x86_64/*.so`
- **Yöntem:** Saf Python (`zipfile` + `struct`), harici araç kullanılmadı. ELF64 program header'larında `PT_LOAD` satırlarının `p_align` değerleri okundu; `p_align >= 16384` ve `16384`'ün katı olmayan değer FAIL sayıldı.
- **Sonuç: 10/10 .so PASS — tüm LOAD segmentleri 16 KB (0x4000) hizalı.**

## Taranan AAR'lar

| AAR | .so sayısı | Sonuç |
|---|---|---|
| onnxruntime-java-bridge-1.28.0.aar | 2 | PASS |
| sherpa-onnx-1.13.8.aar | 8 | PASS |

## Betiğin gerçek çıktısı

```
16 KB ELF page-size alignment denetimi — /Volumes/EX/80-YEREL/hermes-workspace/wt-v9-sprint1/app/libs
Gerekli p_align: 16384 bayt (0x4000)

== onnxruntime-java-bridge-1.28.0.aar ==
  [PASS] jni/arm64-v8a/libonnxruntime4j_jni.so  (abi=arm64-v8a, 86680 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
  [PASS] jni/x86_64/libonnxruntime4j_jni.so  (abi=x86_64, 81192 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
== sherpa-onnx-1.13.8.aar ==
  [PASS] jni/arm64-v8a/libonnxruntime.so  (abi=arm64-v8a, 22249560 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
         PT_LOAD[3] p_align=16384 (0x4000)  -> ok
  [PASS] jni/arm64-v8a/libsherpa-onnx-c-api.so  (abi=arm64-v8a, 4465168 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
  [PASS] jni/arm64-v8a/libsherpa-onnx-cxx-api.so  (abi=arm64-v8a, 440688 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
  [PASS] jni/arm64-v8a/libsherpa-onnx-jni.so  (abi=arm64-v8a, 4771760 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
  [PASS] jni/x86_64/libonnxruntime.so  (abi=x86_64, 25581120 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
         PT_LOAD[3] p_align=16384 (0x4000)  -> ok
  [PASS] jni/x86_64/libsherpa-onnx-c-api.so  (abi=x86_64, 4927096 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
  [PASS] jni/x86_64/libsherpa-onnx-cxx-api.so  (abi=x86_64, 436952 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok
  [PASS] jni/x86_64/libsherpa-onnx-jni.so  (abi=x86_64, 5201192 bayt)
         PT_LOAD[0] p_align=16384 (0x4000)  -> ok
         PT_LOAD[1] p_align=16384 (0x4000)  -> ok
         PT_LOAD[2] p_align=16384 (0x4000)  -> ok

Toplam .so: 10 | PASS: 10 | FAIL: 0
SONUÇ: TÜM LOAD SEGMENTLERİ 16 KB HİZALI
```

## Yorum

- Her iki AAR'ın (onnxruntime köprüsü ve sherpa-onnx) tüm arm64-v8a ve x86_64 JNI kütüphaneleri Android 15+ 16 KB page-size gereksinimini karşılıyor.
- Denetim yalnız statik ELF hizasını ölçer; çalışma-zamanı davranışı için cihazda 16 KB page-size'lı bir emülatör/cihazda test önerilir.
