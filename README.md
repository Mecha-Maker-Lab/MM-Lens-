# MM Lens
تطبيق Android من Mecha Maker Lab: توجَّه الكاميرا نحو أي شيء فيقرؤه ويفسّره، وينتهي بتقرير.

## كيف يعمل
| الجزء | المكان | يحتاج إنترنت |
|---|---|---|
| وسوم الأشياء (80 نوعًا) والنص اللاتيني والرموز | على الجهاز | لا |
| التحليل العميق، ومنه النص العربي والمخططات | نموذج سحابي عند الضغط | نعم |
| الجلسات والتقارير وPDF | على الجهاز | لا |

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
- `domain/`: المنطق دون Android (التتبع، التركيز، الطلبات، قراءة الردود، الجلسة).
- `app/`: الكاميرا والواجهة والتخزين وPDF والإعلانات.
- `server/`: خادم Firebase للتحليل المجاني: التحقق من الحساب والحد اليومي ومكافأة الإعلان.
- `brand/`: مصدر الأيقونة وأداة تصديرها.

## مكونات خارجية
CameraX وCompose وWorkManager وCredential Manager، وMediaPipe مع نموذج EfficientDet-Lite0 (Apache 2.0)، وML Kit وGoogle Mobile Ads (شروط Google).
