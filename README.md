# كاشف المتشابهات الذكي — Smart Similar Finder (Android)

تطبيق أندرويد (Kotlin + Jetpack Compose) يبحث بدقة عالية عن **الملفات المكررة والمتشابهة** (صور، فيديو، مستندات، صوتيات، وغيرها) من ناحية **المحتوى، الشكل، والحجم**، ثم يتيح **الحذف أو النقل أو الحفظ في مجلد أو الرفع إلى Google Drive**.

## الذكاء الاصطناعي وطبقات التحليل (كلها على الجهاز)

| الطبقة | التقنية | ماذا تكتشف |
|---|---|---|
| تطابق تام | الحجم ← بصمة سريعة (أول/آخر 64KB) ← **SHA‑256** كامل | نسخ مطابقة 100% (أي نوع ملف) |
| تشابه بصري للصور | **pHash (DCT)** + **dHash** (أصلي ومعكوس أفقياً) + مدرج الألوان + نسبة الأبعاد | نفس الصورة بحجم/ضغط/جودة/انعكاس مختلف |
| تشابه دلالي للصور | **MediaPipe ImageEmbedder (MobileNetV3)** + LSH + Cosine | صور متشابهة المحتوى حتى مع قص/فلتر |
| ذكاء الوجوه (Best-Shot) | **ML Kit Face Detection** (محلي بالكامل) | يفضّل اللقطة ذات العيون المفتوحة والابتسامة في الصور المتشابهة |
| فيديو | 5 إطارات مفتاحية (pHash+dHash) + المدة | فيديوهات متطابقة بجودة/ضغط مختلف |
| مستندات (نص وصورة) | استخراج نص PDF/DOCX/XLSX/PPTX/TXT + **PdfRenderer** للـ PDF المصوّر + **MinHash + SimHash** | مستندات متشابهة النص أو الفواتير الممسوحة ضوئياً |
| مستندات (معنى) | **MediaPipe TextEmbedder (Universal Sentence Encoder)** | مستندات متقاربة المعنى |
| صوتيات (موجة + بيانات) | **بصمة صوتية PCM (64-bit)** عبر `MediaExtractor`/`MediaCodec` + العنوان/الفنان/المدة | نفس الأغنية أو التلاوة أو رسالة واتساب حتى مع اختلاف الاسم والصيغة |
| تنظيف سريع وأحجام | صور ضبابية، ملفات ضخمة، مرسلات واتساب/تيليجرام، لقطات شاشة قديمة، أحجام متقاربة | تنظيف فوري بضغطة واحدة |

* **مشاركة للبحث عن المتشابه (Share-to-Find Similar)**: شارك أي ملف من أي تطبيق للعثور على كل نسخه في هاتفك.
* **مراجعة سريعة بالسحب (Swipe-to-Clean)** + **مقارنة جنباً إلى جنب مع تكبير متزامن (Pinch-to-Zoom)**.
* **الخزنة الآمنة (14 يوماً)**: نقل آمن للملفات مع استعادة بضغطة واحدة لنفس مجلدها الأصلي قبل الحذف النهائي.
* **الحارس الذكي الأسبوعي للتخزين**: فحص تلقائي خفيف أسبوعياً أثناء الشحن عبر `WorkManager` (إشعار فقط دون حذف تلقائي).
* **لوحة خريطة التكرار (Insights Dashboard)**: توزيع المساحة القابلة للتوفير حسب النوع وأكثر مجلد مسبّب للتكرار.
* **الخصوصية**: كل التحليل يتم 100% على هاتفك دون إرسال ملفات لأي خادم. الإنترنت يُستخدم فقط للرفع إلى Drive بطلبك أو فحص التحديثات.
* **اختبارات وحدة** (JUnit) تتحقق من البصمات البصرية والصوتية والنصية والتجميع وجودة الوجوه: `./gradlew testDebugUnitTest`.
* **CI**: GitHub Actions يبني نسختَي `arm64-v8a` و`universal` ويشغّل الاختبارات عند كل push، وينشر Release عند وسم `v*`.

## الإجراءات
* **حذف**: سلة المهملات في أندرويد 11+ (قابلة للاسترجاع) أو حذف نهائي (مع إذن الوصول لكل الملفات).
* **نقل / حفظ نسخة**: إلى أي مجلد تختاره (SAF)، مع مجلد فرعي لكل مجموعة (اختياري).
* **Google Drive**: رفع إلى مجلد "ملفات متشابهة - كاشف المتشابهات" مع مجلد فرعي لكل مجموعة، مع خيار "رفع ثم حذف من الهاتف".

## البناء
```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # موقّع بمفتاح debug افتراضياً — استبدله بمفتاحك قبل النشر
```
المتطلبات: JDK 17+، Android SDK 35. أو افتح المجلد في **Android Studio** وشغّل `app`.

## تفعيل رفع Google Drive (مرة واحدة)
الرفع يستخدم Google Identity Authorization بنطاق `drive.file` (يرى التطبيق ملفاته فقط). يلزم إعداد OAuth:
1. في [Google Cloud Console](https://console.cloud.google.com/) أنشئ/اختر مشروعاً وفعّل **Google Drive API**.
2. **APIs & Services → OAuth consent screen**: أضف نفسك كمستخدم اختبار، وأضف النطاق `.../auth/drive.file`.
3. **Credentials → Create credentials → OAuth client ID → Android**:
   * Package name: `com.similarfinder.app`
   * SHA‑1: الناتج من `./gradlew signingReport` (أو `keytool -list -v -keystore ~/.android/debug.keystore -storepass android`)
4. أعد التشغيل وجرّب "Drive → رفع". (لا حاجة لوضع Client ID في الكود.)

## الأذونات
* `READ_MEDIA_IMAGES/VIDEO/AUDIO` (أندرويد 13+) أو `READ_EXTERNAL_STORAGE`.
* `MANAGE_EXTERNAL_STORAGE` (الوصول لكل الملفات): لفحص المستندات والملفات الأخرى، وللحذف المباشر. التطبيق يعمل بدونه للوسائط فقط (مع نوافذ تأكيد من النظام). ملاحظة: Google Play يقيّد هذا الإذن؛ للتثبيت اليدوي لا مشكلة.
* `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC` / `WAKE_LOCK` / `POST_NOTIFICATIONS` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: لاستمرار الفحص والنقل والرفع إلى Google Drive في الخلفية عند الخروج من التطبيق أو إطفاء الشاشة مع إشعار حيّ بالتقدّم وإشعار عند الاكتمال.
* `REQUEST_INSTALL_PACKAGES`: لتثبيت تحديثات التطبيق التلقائية مباشرة من داخل التطبيق.

## هيكل المشروع
```
app/src/main/java/com/similarfinder/app/
 ├─ MainActivity.kt, MainViewModel.kt, SimilarApp.kt
 ├─ data/Models.kt                    نماذج البيانات والإعدادات
 ├─ scan/FileLister.kt                جمع الملفات (MediaStore + مسح مباشر)
 ├─ scan/Hashing.kt                   SHA‑256 + ذاكرة البصمات مع التنظيف التلقائي
 ├─ scan/ImageAnalyzer.kt             pHash/dHash/ألوان/وضوح + تحميل الصور والفيديو + EXIF
 ├─ scan/TextAnalyzer.kt              استخراج النص + MinHash/SimHash
 ├─ scan/AiEngines.kt                 MediaPipe (صور + نصوص)
 ├─ scan/ScanEngine.kt                المحرك: تطابق، تشابه، تجميع غير متسلسل، اختيار الأفضل
 ├─ scan/ScanForegroundService.kt     خدمة الفحص في الخلفية والإشعارات
 ├─ actions/FileActions.kt            حذف + مزامنة المعرض / نسخ ونقل آمن / رفع Drive
 ├─ actions/TransferForegroundService.kt خدمة النقل والنسخ والرفع في الخلفية
 ├─ update/AppUpdater.kt              التحقق التلقائي من التحديثات وتنزيلها وتثبيتها
 └─ ui/Screens.kt, Theme.kt           واجهة Compose (RTL)
```

## ضبط الدقة
من الإعدادات: حساسية التشابه البصري، عتبة الذكاء الاصطناعي (الافتراضي 92%)، عتبة المستندات، تفاوت الحجم، الحد الأدنى لحجم الملف، وتفعيل/إيقاف التحقق التلقائي من التحديثات.
