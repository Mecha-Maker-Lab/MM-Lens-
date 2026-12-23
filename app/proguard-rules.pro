# MediaPipe يصل إلى أصنافه من الكود الأصلي بالاسم
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.proto.**
-dontwarn com.google.auto.value.**
-dontwarn javax.lang.model.**
-assumenosideeffects class android.util.Log { public static int v(...); public static int d(...); public static int i(...); }
# ميزة ImageEmbedder في MediaPipe غير مستخدمة هنا ومكتبتها الاختيارية غير مضمّنة
-dontwarn com.google.ai.edge.litertlm.**
