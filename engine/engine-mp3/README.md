# engine-mp3

MP3 encoding for the LinkLift engine: decodes an audio stream with `MediaCodec` and encodes it
to MP3 with [LAME](https://lame.sourceforge.io/) via a small JNI bridge (`Mp3Encoder`,
`AudioToMp3Converter`).

## License

The LAME sources in `src/main/cpp/lame/` are licensed under the **GNU Library General Public
License v2 (LGPL-2.0)**; see the headers in those files. The rest of this module (the JNI
bridge and Kotlin code) is MIT, like the rest of the engine.

This module is deliberately separate: apps that don't need MP3 output (or that can't
distribute LGPL code in their APK) don't depend on it.

## Native symbols

The JNI functions in `mp3_encoder_jni.cpp` encode the Kotlin package and class name
(`Java_com_rjnsdev_linklift_engine_mp3_Mp3Encoder_*`). Renaming or moving `Mp3Encoder`
requires renaming those functions too, or the library fails at runtime with
`UnsatisfiedLinkError`. `Mp3ConversionInstrumentedTest` covers this.
