"""Run manually with Python 3 and the project's FFmpeg/ffprobe on PATH."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import statistics
import subprocess
import time


def run(command, cwd):
    return subprocess.run(command, cwd=cwd, check=True, capture_output=True, text=True, timeout=120).stdout


def probe(ffprobe, filename, cwd):
    return json.loads(run([ffprobe, "-v", "error", "-show_streams", "-show_format", "-of", "json", filename], cwd))


def verify_streams(metadata):
    streams = metadata["streams"]
    assert len(streams) == 2
    video = next(stream for stream in streams if stream["codec_type"] == "video")
    audio = next(stream for stream in streams if stream["codec_type"] == "audio")
    assert (video["codec_name"], video["width"], video["height"], video["pix_fmt"]) == ("h264", 720, 1280, "yuv420p")
    assert video["r_frame_rate"] == "25/1" and video["time_base"] == "1/12800"
    assert (audio["codec_name"], audio["sample_rate"], audio["channels"]) == ("aac", "44100", 2)
    return {"container_seconds": float(metadata["format"]["duration"]), "video": video, "audio": audio}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New directory for inputs, outputs and results.json")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--ffprobe", default="ffprobe")
    args = parser.parse_args()
    cwd = args.output.resolve()
    cwd.mkdir(parents=True)
    ffmpeg = [args.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y"]
    encoding = ["-c:v", "libx264", "-pix_fmt", "yuv420p", "-r", "25", "-video_track_timescale", "12800",
                "-c:a", "aac", "-ar", "44100", "-ac", "2", "-b:a", "128k"]
    result = {"platform": platform.platform(), "logical_processors": os.cpu_count(),
              "ffmpeg": run([args.ffmpeg, "-version"], cwd).splitlines()[0],
              "ffprobe": run([args.ffprobe, "-version"], cwd).splitlines()[0], "fixtures": [], "rounds": []}
    videos = [f"shot-{index}.mp4" for index in range(1, 6)]
    for index, video in enumerate(videos, start=1):
        command = ffmpeg + ["-filter_threads", "1", "-f", "lavfi", "-i", "testsrc2=size=720x1280:rate=25",
                            "-f", "lavfi", "-i", f"sine=frequency={300 + 50 * index}:sample_rate=44100",
                            "-map", "0:v:0", "-map", "1:a:0", "-vf", f"hue=h={20 * index},setsar=1",
                            "-t", "1.6"] + encoding + ["-movflags", "+faststart", video]
        run(command, cwd)
        result["fixtures"].append({"file": video, "command": command, "bytes": (cwd / video).stat().st_size,
                                   "sha256": hashlib.sha256((cwd / video).read_bytes()).hexdigest(),
                                   **verify_streams(probe(args.ffprobe, video, cwd))})
    total = sum(shot["container_seconds"] for shot in result["fixtures"])
    (cwd / "concat_list.txt").write_text("".join(
        f"file '{shot['file']}'\nduration {shot['container_seconds']:.6f}\n" for shot in result["fixtures"]),
        encoding="ascii")
    copy = ffmpeg + ["-f", "concat", "-safe", "0", "-i", "concat_list.txt", "-map", "0:v:0", "-map", "0:a:0",
                     "-c", "copy", "-video_track_timescale", "12800", "-movflags", "+faststart"]
    entries = "".join(f"[{index}:v:0][{index}:a:0]" for index in range(len(videos)))
    encode = ffmpeg + [arg for video in videos for arg in ("-i", video)] + [
        "-filter_complex", entries + "concat=n=5:v=1:a=1[v][a]", "-map", "[v]", "-map", "[a]"] + encoding + [
        "-movflags", "+faststart"]
    for round_number in range(4):
        for method, base_command in (("copy", copy), ("encode", encode)):
            output = f"{method}-{round_number}.mp4"
            command = base_command + [output]
            start = time.perf_counter_ns()
            run(command, cwd)
            elapsed = (time.perf_counter_ns() - start) / 1e6
            info = verify_streams(probe(args.ffprobe, output, cwd))
            for seconds in (info["container_seconds"], float(info["video"]["duration"]), float(info["audio"]["duration"])):
                assert abs(seconds - total) <= 0.15, (output, seconds, total)
            run([args.ffmpeg, "-hide_banner", "-v", "error", "-xerror", "-i", output,
                 "-map", "0:v:0", "-map", "0:a:0", "-f", "null", "-"], cwd)
            result["rounds"].append({"round": round_number, "warmup": round_number == 0, "method": method,
                                     "elapsed_ms": elapsed, "bytes": (cwd / output).stat().st_size,
                                     "command": command, **info})
    result["summary"] = {}
    for method in ("copy", "encode"):
        samples = [row["elapsed_ms"] for row in result["rounds"] if row["method"] == method and not row["warmup"]]
        result["summary"][method] = {"median_ms": statistics.median(samples),
                                     "min_ms": min(samples), "max_ms": max(samples)}
    (cwd / "results.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result["summary"], indent=2))


if __name__ == "__main__":
    main()
