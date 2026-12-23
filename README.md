# MM Lens
تطبيق Android من Mecha Maker Lab: توجَّه الكاميرا نحو أي شيء فيقرؤه ويفسّره ويوثّقه، وينتهي بتقرير.

## دورة التفاعل
«رصد ← فهم أعمق ← قياس وتوثيق ← متابعة». شاشة الكاميرا نظيفة: الصورة، وشريط العدسات، وزر التجميد. كل ما عدا ذلك في بطاقة تفتح عند لمس عنصر.

| الجزء | المكان | يحتاج إنترنت |
|---|---|---|
| وسوم الأشياء (80 نوعًا) والنص اللاتيني والرموز والعدّ الحي | على الجهاز | لا |
| اسم العنصر عند فتح بطاقته (نحو 640 اسمًا)، والتشابه مع مرجع، والتثبيت والتتبع | على الجهاز | لا |
| القياس بالواقع المعزز (ARCore)، أو من صورة فيها بطاقة بنكية أو ورقة A4 | على الجهاز | لا |
| البحث العميق، ومنه النص العربي والمخططات، وفحص العيوب، والعدّ الدقيق، والترجمة | نموذج سحابي عند الضغط | نعم |
| السجل والبحث فيه وPDF | على الجهاز | لا |

الوضع الحر (أيقونة العين): قراءة وتعرف فقط، دون بطاقة ولا سجل ولا إرسال.

## البناء
يلزم JDK 21 وAndroid SDK 37.
```bash
./gradlew :domain:test :app:testDebugUnitTest
```
```bash
./gradlew :app:assembleRelease
```
الإعدادات من متغيرات البيئة أو ملف `.env` (لا يُرفع): `MMLENS_SERVER_URL`، `MMLENS_GOOGLE_WEB_CLIENT_ID`، `MMLENS_ADMOB_APP_ID`، `MMLENS_ADMOB_INTERSTITIAL_ID`، `MMLENS_ADMOB_REWARDED_ID`، `MMLENS_KEYSTORE_PATH`، `MMLENS_KEYSTORE_PASSWORD`، `MMLENS_KEY_ALIAS`، `MMLENS_KEY_PASSWORD`. من دونها تُستخدم معرّفات Google التجريبية للإعلانات، ويعمل التحليل بمفتاح المستخدم.

## الأجزاء
- `domain/`: المنطق دون Android (التتبع، العدسات، التثبيت، القياس، الطلبات وقراءة الردود، السجل والبحث فيه).
- `app/`: الكاميرا والواجهة والتخزين وPDF والإعلانات.
- `server/`: خادم Firebase للتحليل المجاني: التحقق من الحساب والحد اليومي ومكافأة الإعلان.
- `brand/`: مصدر الأيقونة وأداة تصديرها.

## مكونات خارجية
CameraX وCompose وWorkManager وCredential Manager (Apache 2.0)، وMediaPipe مع نماذج EfficientDet-Lite0 وEfficientNet-Lite0 وMobileNet V3 (Apache 2.0)، وARCore وML Kit وGoogle Mobile Ads (شروط Google).
