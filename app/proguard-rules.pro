# MediaPipe يصل إلى أصنافه من الكود الأصلي بالاسم
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.proto.**
-dontwarn com.google.auto.value.**
-dontwarn javax.lang.model.**
-assumenosideeffects class android.util.Log { public static int v(...); public static int d(...); public static int i(...); }
# مكتبة اختيارية تشير إليها MediaPipe لنماذج لغوية لا نستخدمها، وهي غير مضمّنة
-dontwarn com.google.ai.edge.litertlm.**
# ML Kit تنشئ هذه الأصناف بالاسم. قاعدة المكتبة تبقي الصنف وحده، وR8 الحديث يحذف منشئه فيتوقف التطبيق عند فتح الكاميرا
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
# سجل MediaPipe يبحث عن نفسه في سلسلة الاستدعاء عند بدئه. دمج دواله يفشل ذلك، فتتعطل الوسوم الحية وتسمية العناصر
-keep class com.google.common.flogger.** { *; }
