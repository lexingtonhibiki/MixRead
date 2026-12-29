# MixRead US English pronunciation

The audio files in `en-us/` contain synthetic readings of the English terms in
MixRead's curated vocabulary. They are generated offline with Piper 1.3.0.
MixRead ships the short recordings and plays them directly from the app.

The voice is `en_US-ljspeech-medium` from the Piper Voices repository, pinned to
`cf910fb59f1d79ab3b625a63993a108751c6c25d`. The voice model card identifies
the single US English speaker and the public-domain LJ Speech training dataset.
The ONNX model and Piper engine are build-time inputs and are not included in
the APK. [Piper voice model card](https://huggingface.co/rhasspy/piper-voices/blob/cf910fb59f1d79ab3b625a63993a108751c6c25d/en/en_US/ljspeech/medium/MODEL_CARD)

Regenerate the audio from `android/legado-md3` with Python 3.12, Piper 1.3.0
and FFmpeg with libmp3lame. Put the pinned model and its `.onnx.json` next
to each other. The generator verifies both model hashes and checks that the
assets cover the current English phrases.

```sh
python tools/generate-mixread-pronunciation.py --model /path/to/en_US-ljspeech-medium.onnx
python tools/generate-mixread-pronunciation.py --check
```
