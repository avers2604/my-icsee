# HEVC on the host — direct Kotlin versus a packed Rust JNI call

Keep the Android stream on Kotlin. Across three Linux runs the Rust implementation saved 0.9–3.3 µs per synthetic frame with 48 fragments. It took more time on every mixed stream. The ranking varied for short frames. The test starts with all packets in memory, so it omits the wait for the final packet that the native interface requires.

## What changed

The [earlier experiment](KOTLIN-K13-COMPLETE-FRAME-PROBE.md) compared two implementations that both packed and unpacked each frame. This probe adds a direct Kotlin reference with the same packet parser and assembler lifetime as the video loop in `HevcRtspPump`. The three paths use the same raw packet arrays and produce the same owned output, a four-byte timestamp followed by Annex B bytes.

| Mode | Work included in each measured batch |
| --- | --- |
| DIRECT | Parse each raw datagram with `HevcRtpPacket.parse` and feed one `HevcRtpAssembler` for the whole stream. Retain its fragment buffer across frames. Serialize each completed frame. |
| PACKED | Build a new length-prefixed envelope per frame, unpack and assemble in Kotlin with the previous probe, then serialize. |
| JNI | Build the same envelope, copy through the C bridge, parse and assemble in Rust, and copy the result to a new JVM array. |

Each batch starts at sequence 65520 and RTP timestamp 0xfffff448. Both counters wrap. A checksum and volatile reference make each output observable. A separate pass checks every byte against the NALs generated before packetization, including the previous output after producing its successor.

## Reproduce

Use Linux with a JDK 17 selected by `JAVA_HOME`, Kotlin CLI, Rust and GCC on the path. Run from the repository root. The script creates and removes a temporary build directory. It uses no camera, network, Android SDK, Gradle build or external Rust crates.

```bash
bash scripts/native_frame_stream.sh --verify-only
for run in 1 2 3
do
  bash scripts/native_frame_stream.sh > "frame-$run.tsv" 2> "frame-$run.log" || exit 1
done
```

All three runs passed 12 Rust tests and both JVM checks with `-Xcheck:jni`. The Rust tests include exact capacity, an untouched destination on rejection, the 256-NAL boundary and a one-byte overrun of the 1 MiB input cap. The JVM checks covered 2,432 sequential frames per path, the 64-packet and 1 MiB limits and their first invalid sizes. Flipping the high bit of each of the 10,070 bytes in one mixed frame yielded 9,912 identical outputs and 158 matching rejections between packed Kotlin and JNI. Input remained unchanged.

Timing runs use a fresh JVM without checked JNI, two active processors, a 192 MiB heap and Serial GC. Each workload rotates mode order across 16 warmups and 24 timed batches. The TSV includes every batch duration in nanoseconds. Divide by the frame count before computing the median or the nearest-rank 95th percentile of batch averages. These samples do not measure individual frame tail latency.

## Local measurements

Linux x86-64, AMD EPYC 9V74, Temurin 17.0.21.1, Kotlin 2.0.21, Rust 1.100.1, GCC 14.2.0. Production Kotlin `HevcRtp.kt` Git blob `cce78062aa8acdff09c833bc97ab397a2ec653d4`. Figures are medians of the three run medians in **ns/frame**.

| Workload | Frames per batch | DIRECT | PACKED | JNI |
| --- | ---: | ---: | ---: | ---: |
| Single 1,400-byte NAL | 1,024 | 613.2 | 1,941.4 | 627.5 |
| One aggregate with two 640-byte NALs | 1,024 | 625.9 | 1,232.5 | 631.9 |
| 48 fragments of one 67,058-byte NAL | 128 | 22,446.1 | 58,202.4 | 20,870.0 |
| Aggregate, one single NAL and six fragments | 256 | 2,283.0 | 8,322.7 | 3,371.4 |

A comparison with packed Kotlin alone would overstate the benefit. At 30 fragmented frames per second the gap between the direct and JNI medians here amounts to about 47 µs of batch time per second. Host scheduling, garbage collection and JIT compilation affect these figures.

Before enabling a native path, measure packet collection delay, recovery after packet loss, decoder handoff, sustained memory, energy and frame delivery on physical Android ARM64 devices. Preserve Kotlin handling for frames outside this probe's envelope. This experiment adds no native library to any APK and changes no camera protocol or authentication behavior.
