// منطق الخادم دون Firebase حتى يُختبر وحده
const crypto = require("node:crypto");

const FREE_PER_DAY = 10; // تحليلات الصور المجانية لكل مستخدم يوميًا
const TEXT_PER_DAY = 20; // ملخصات التقارير لا تُحسب من العشرة، لكن لها سقف يمنع إساءة الاستخدام
const MAX_IMAGE = 4_000_000; // حروف base64
const MAX_PROMPT = 30_000;

const day = (ms) => new Date(ms).toISOString().slice(0, 10);

/** يحجز طلبًا واحدًا. يعيد الحالة الجديدة، أو null إن انتهى الرصيد. */
function take(user, now, isImage) {
  const today = day(now);
  const u = { bonus: 0, ...user };
  if (u.day !== today) Object.assign(u, { day: today, images: 0, texts: 0 });
  if (!isImage) return u.texts < TEXT_PER_DAY ? { ...u, texts: u.texts + 1, last: "text" } : null;
  if (u.images < FREE_PER_DAY) return { ...u, images: u.images + 1, last: "free" };
  // رصيد الإعلانات يُستخدم بعد المجاني ولا ينتهي مع اليوم
  return u.bonus > 0 ? { ...u, bonus: u.bonus - 1, last: "bonus" } : null;
}

/** يعيد الرصيد إن فشل النموذج، فلا يخسر المستخدم تحليلًا لم يحصل عليه. */
function refund(user, kind, today) {
  if (kind === "bonus") return { ...user, bonus: user.bonus + 1 };
  if (user.day !== today) return user;
  const field = kind === "text" ? "texts" : "images";
  return { ...user, [field]: Math.max(0, user[field] - 1) };
}

function validate(body) {
  if (typeof body?.prompt !== "string" || !body.prompt.trim() || body.prompt.length > MAX_PROMPT) return false;
  if (body.image === undefined) return true;
  return typeof body.image === "string" && body.image.length > 0 && body.image.length <= MAX_IMAGE && /^[A-Za-z0-9+/]+=*$/.test(body.image);
}

/** يتحقق من توقيع Google على إشعار المكافأة (AdMob SSV). keys: خريطة رقم المفتاح ← PEM. */
function verifyReward(rawQuery, keys) {
  const cut = rawQuery.indexOf("&signature=");
  if (cut < 0) return null;
  const q = new URLSearchParams(rawQuery);
  const pem = keys[q.get("key_id")];
  if (!pem) return null;
  const ok = crypto.verify("sha256", Buffer.from(rawQuery.slice(0, cut)), pem, Buffer.from(q.get("signature"), "base64url"));
  // نقرأ الحقول من الجزء الموقّع وحده
  const signed = new URLSearchParams(rawQuery.slice(0, cut));
  const uid = signed.get("user_id"), id = signed.get("transaction_id");
  return ok && uid && id && /^[\w-]+$/.test(uid) && /^[\w-]+$/.test(id) ? { uid, id, unit: signed.get("ad_unit") } : null;
}

module.exports = { take, refund, validate, verifyReward, day, FREE_PER_DAY, TEXT_PER_DAY };
