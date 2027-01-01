# كاشف المتشابهات الذكي — Smart Similar Finder (Android)

تطبيق أندرويد (Kotlin + Jetpack Compose) يبحث بدقة عالية عن **الملفات المكررة والمتشابهة** (صور، فيديو، مستندات، صوتيات، وغيرها) من ناحية **المحتوى، الشكل، والحجم**، ثم يتيح **الحذف أو النقل أو الحفظ في مجلد أو الرفع إلى Google Drive**.

## الذكاء الاصطناعي وطبقات التحليل (كلها على الجهاز)

| الطبقة | التقنية | ماذا تكتشف |
|---|---|---|
| تطابق تام | الحجم ← بصمة سريعة (أول/آخر 64KB) ← **SHA‑256** كامل | نسخ مطابقة 100% (أي نوع ملف) |
| تشابه بصري للصور | **pHash (DCT)** + **dHash** + مدرج الألوان + نسبة الأبعاد | نفس الصورة بحجم/ضغط/جودة مختلفة |
| تشابه دلالي للصور | **MediaPipe ImageEmbedder (MobileNetV3)** + LSH + Cosine | صور متشابهة المحتوى حتى مع قص/فلتر |
| فيديو | 5 إطارات مفتاحية (pHash+dHash) + المدة | فيديوهات متطابقة بجودة/ضغط مختلف |
| مستندات (نص) | استخراج نص PDF/DOCX/XLSX/PPTX/TXT… ثم **MinHash + SimHash** | مستندات متشابهة النص (تدعم العربية) |
| مستندات (معنى) | **MediaPipe TextEmbedder (Universal Sentence Encoder)** | مستندات متقاربة المعنى |
| صوتيات | العنوان/الفنان (Metadata) + المدة | نفس الأغنية بصيغ مختلفة |
| أحجام متقاربة | تجميع حسب النوع والامتداد وتفاوت % | وضع منفصل (ثقة أقل) |

* **اقتراح الأفضل للاحتفاظ**: الدقة، الحجم، الوضوح (تباين لابلاس)، موقع الملف (الكاميرا مقابل واتساب/تنزيلات)، وأسماء النسخ `(1)` و`copy`.
* **ذاكرة بصمات (SQLite)**: الفحص الثاني أسرع بكثير.
* **الخصوصية**: لا تُرسل أي ملفات لأي خادم. الإنترنت يُستخدم فقط عند رفعك إلى Drive.

* **قواعد الاحتفاظ**: من زر «تحديد ذكي» اختر الاحتفاظ بالأفضل (ذكاء اصطناعي) أو الأقدم أو الأحدث أو الأكبر حجماً.
* **اختبارات وحدة** (JUnit + Robolectric) تتحقق من دقة البصمات الإدراكية ومقارنة النصوص: `./gradlew testDebugUnitTest`.
* **CI**: GitHub Actions يبني APK ويشغّل الاختبارات عند كل push، وينشر Release عند وسم `v*`.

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
