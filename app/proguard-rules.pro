# Sherpa-ONNX JNI classes and native methods
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# LiteRT-LM JNI and reflection classes
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**

# Keep native methods everywhere
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Keep AIDL / IPC service interfaces
-keep class com.vboard.app.llm.** { *; }
