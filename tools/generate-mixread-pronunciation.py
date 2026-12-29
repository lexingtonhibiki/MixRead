"""Build the bundled US English audio from the pinned Piper voice."""

import argparse
import hashlib
import io
import json
import re
import subprocess
import wave
from pathlib import Path


PROJECT = Path(__file__).resolve().parents[1]
LEXICON = PROJECT / "app/src/main/java/io/legado/app/mixread/CuratedWords.kt"
AUDIO = PROJECT / "app/src/main/assets/mixread/pronunciation/en-us"
MODEL_SHA256 = "6f52a751e2349abe7a76735eb09dc1875298c77ea2342ffd2fef79ff81b87f22"
CONFIG_SHA256 = "141d612cc0a95ed7efc1ca936b845c2364967f2e9217c5dbfcf69fc4d6c65860"
QUOTED = r'"(?:[^"\\]|\\.)*"'
ENTRY_START = r"(?m)^\s*(?:Word|noun|item|modifier|quality|manner|past)\(\s*"
WORD = re.compile(rf"{ENTRY_START}{QUOTED}\s*,\s*{QUOTED}\s*,\s*({QUOTED})\s*,")


def sha256(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def phrases():
    source = LEXICON.read_text(encoding="utf-8")
    entries = WORD.findall(source)
    if not entries or len(entries) != len(re.findall(ENTRY_START + '"', source)):
        raise ValueError("Could not read every English term in CuratedWords.kt")
    terms = {}
    for entry in entries:
        english = json.loads(entry)
        slug = re.sub(r"[^a-z0-9]+", "-", english.lower()).strip("-")
        if not slug or terms.setdefault(slug, english) != english:
            raise ValueError(f"Pronunciation asset collision for {english!r}")
    return terms


def build_voice(model):
    import onnxruntime
    from piper import PiperConfig, PiperVoice

    config = model.with_name(model.name + ".json")
    if sha256(model) != MODEL_SHA256 or sha256(config) != CONFIG_SHA256:
        raise ValueError("The Piper model or config differs from the pinned voice")
    onnxruntime.set_seed(0)
    options = onnxruntime.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    session = onnxruntime.InferenceSession(
        str(model), sess_options=options, providers=["CPUExecutionProvider"]
    )
    return PiperVoice(session=session, config=PiperConfig.from_dict(
        json.loads(config.read_text(encoding="utf-8"))
    ))


def render(voice, ffmpeg, english):
    from piper import SynthesisConfig

    wav = io.BytesIO()
    with wave.open(wav, "wb") as writer:
        voice.synthesize_wav(english, writer, SynthesisConfig(length_scale=1.04, volume=0.75))
    return subprocess.run(
        [ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-threads", "1",
         "-i", "pipe:0", "-map_metadata", "-1", "-codec:a", "libmp3lame", "-b:a", "32k",
         "-write_xing", "0", "-id3v2_version", "0", "-f", "mp3", "pipe:1"],
        input=wav.getvalue(), stdout=subprocess.PIPE, check=True,
    ).stdout


def report(terms):
    expected = {f"{slug}.mp3" for slug in terms}
    actual = {path.name for path in AUDIO.glob("*.mp3")}
    if actual != expected:
        raise ValueError(f"Unexpected assets {sorted(actual - expected)}, missing {sorted(expected - actual)}")
    return {
        "locale": "en-US",
        "modelSha256": MODEL_SHA256,
        "phrases": len(terms),
        "bytes": sum((AUDIO / name).stat().st_size for name in expected),
        "files": {name: sha256(AUDIO / name) for name in sorted(expected)},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", type=Path, help="Pinned en_US-ljspeech-medium.onnx and adjacent JSON")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--check", action="store_true", help="Check existing audio against the lexicon")
    args = parser.parse_args()
    terms = phrases()
    if not args.check:
        if args.model is None:
            parser.error("--model is required when building audio")
        voice = build_voice(args.model)
        AUDIO.mkdir(parents=True, exist_ok=True)
        for slug, english in terms.items():
            audio = render(voice, args.ffmpeg, english)
            if len(audio) < 256:
                raise ValueError(f"Synthesis produced no usable audio for {english!r}")
            pending = AUDIO / f"{slug}.mp3.part"
            pending.write_bytes(audio)
            pending.replace(AUDIO / f"{slug}.mp3")
    print(json.dumps(report(terms), indent=2))


if __name__ == "__main__":
    main()
