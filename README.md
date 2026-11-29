# PUBG Recorder PRO (Android / Kotlin)
- افتح المجلد في KlencodIDE أو Android Studio. AGP 8.7.3 / Kotlin 2.1.0 / Gradle 8.14 / Java 17 / compileSdk 34 / minSdk 29.
- لا توجد مكتبات خارجية. ملفا gradlew/gradle-wrapper.jar غير مضمَّنين (بيئة بلا إنترنت)؛ استخدم Gradle 8.14 من الـ IDE.
- الملفات: MainActivity, GalleryActivity, CaptureRequestActivity, RecordingService, FloatingControllerService, ScreenRecorder, VideoEncoder, AudioRecorder, Capabilities, AppSettings, RecorderState.
- الحفظ: Movies/PUBG Recorder PRO عبر MediaStore.

## حالة الاختبار (صريحة)
لم يُبنَ المشروع ولم يُجرَّب على أي جهاز: بيئة الإنشاء بلا Android SDK ولا إنترنت. كل ما يلي غير مختبَر فعلياً:
البناء، التسجيل، الصوت الداخلي مع PUBG، الميكروفون، الدمج، الإيقاف المؤقت، النافذة العائمة، المعرض، الحرارة، التسجيل الطويل.
حدود معروفة: (1) إذا قُتلت العملية فجأة قد يتلف MP4 لأن MediaMuxer يكتب الفهرس عند الإغلاق. (2) PUBG قد تمنع AudioPlaybackCapture فيصدر تحذير. (3) النافذة العائمة تظهر داخل التسجيل (يمكن تصغيرها لنقطة). (4) في Android 14 اختر "الشاشة بالكامل" في نافذة الإذن.
