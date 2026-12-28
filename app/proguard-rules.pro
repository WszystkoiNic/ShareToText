# Created from native code (jni.cpp).
-keep class io.github.wszystkoinic.sharetotext.OcrLine { <init>(...); }
# Called from there.
-keep interface io.github.wszystkoinic.sharetotext.FoundListener { void onFound(float[]); }
