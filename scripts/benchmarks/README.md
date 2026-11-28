# Video thumbnail benchmark

The benchmark calls `Parser.getThumbnail` on a local file, alternately enabling and disabling `use_jcodec_for_video_thumbs`. It times seeking, decoding, resizing and returning a DLNA thumbnail. The FFmpeg measurement includes starting the process. File metadata is read before timing. The benchmark bypasses the stored thumbnail cache and uses the same running JVM and warm filesystem cache for both methods. Each file and position gets three warm-up pairs and nine measured pairs. The output reports the median and counts requests that reached FFmpeg with JCodec enabled.

## Reproduce

Run these commands from the checkout on Linux or macOS with Maven, Java 17 and FFmpeg on the path.

```sh
mvn resources:resources compiler:compile dependency:build-classpath -Dmdep.outputFile=target/benchmark-cp
java -Xmx1g -cp "target/classes:$(cat target/benchmark-cp)" \
  scripts/benchmarks/ThumbnailBenchmark.java \
  src/test/resources/net/pms/parsers/video-h264-aac.mp4 4
```

To compare seeking exactly to a keyframe at 4 seconds and between keyframes at 5 seconds, generate the 25 fps fixtures below. Adjust the font path for the numbered fixture if necessary.

```sh
ffmpeg -f lavfi -i testsrc2=size=1280x720:rate=25 \
  -vf "drawtext=fontfile=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf:text='%{n}':fontsize=110:fontcolor=white:box=1:boxcolor=black:x=(w-tw)/2:y=(h-th)/2" \
  -t 8 -c:v libx264 -pix_fmt yuv420p -threads 3 -preset veryfast \
  -g 50 -keyint_min 50 -sc_threshold 0 -bf 2 numbered-720p.mp4
ffmpeg -f lavfi -i testsrc2=size=1920x1080:rate=25 \
  -t 8 -c:v libx264 -pix_fmt yuv420p -threads 3 -preset veryfast \
  -g 50 -keyint_min 50 -sc_threshold 0 -bf 2 test-1080p.mp4
java -Xmx1g -cp "target/classes:$(cat target/benchmark-cp)" \
  scripts/benchmarks/ThumbnailBenchmark.java numbered-720p.mp4 4 5
```

## Measurements

Linux x86-64, 9 logical CPUs available, OpenJDK 17.0.21.1, FFmpeg 7.1.5 and JCodec 0.2.5. Times are milliseconds per thumbnail on this machine.

| Input | Seek (s) | FFmpeg (ms) | JCodec enabled (ms) | FFmpeg fallbacks with JCodec enabled |
|---|---:|---:|---:|---:|
| `video-h264-aac.mp4` | 4 | 109.3 | 200.7 | 0/9 |
| `video-h264-heaac.mp4` | 4 | 115.2 | 240.1 | 0/9 |
| `video-h264-6ch-ac4.mp4` | 4 | 108.9 | 205.9 | 9/9 |
| `video-h264-6ch-ac4.mp4` | 5 | 117.9 | 514.2 | 0/9 |
| `numbered-720p.mp4` | 4 | 118.7 | 37.9 | 0/9 |
| `numbered-720p.mp4` | 5 | 119.8 | 492.8 | 0/9 |
| `test-1080p.mp4` | 4 | 141.8 | 61.2 | 0/9 |
| `test-1080p.mp4` | 5 | 159.4 | 986.1 | 0/9 |

On the numbered 720p fixture both backends returned frame 100 at 4 seconds and frame 125 at 5 seconds. Frame 100 is a keyframe. For frame 125 JCodec must decode intermediate pictures. In the 6-channel AC-4 fixture at 4 seconds JCodec encountered a video reference-picture error. All nine attempts succeeded through FFmpeg, and their times include the failed JCodec attempt.
