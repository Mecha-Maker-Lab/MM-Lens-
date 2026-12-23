// منطق الخادم دون Firebase حتى يُختبر وحده
const crypto = require("node:crypto");

const FREE_PER_DAY = 10; // تحليلات الصور المجانية لكل مستخدم يوميًا
const TEXT_PER_DAY = 40; // الترجمة وملخصات التقارير لا تُحسب من العشرة، لكن لها سقف يمنع إساءة الاستخدام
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

/** تحليلات الصور المتبقية: مجاني اليوم مع رصيد الإعلانات. */
function left(user, now) {
  const used = user.day === day(now) ? user.images || 0 : 0;
  return Math.max(0, FREE_PER_DAY - used) + (user.bonus || 0);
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

/**
 * يتحقق من توقيع Google على إشعار المكافأة (AdMob SSV). keys: خريطة رقم المفتاح ← PEM.
 * null: توقيع غير صالح. دون uid: إشعار سليم لا يخص مستخدمًا، مثل فحص الرابط من لوحة AdMob.
 */
function verifyReward(rawQuery, keys) {
  const cut = rawQuery.indexOf("&signature=");
  if (cut < 0) return null;
  const tail = new URLSearchParams(rawQuery.slice(cut + 1));
  const pem = keys[tail.get("key_id")];
  if (!pem) return null;
  const content = rawQuery.slice(0, cut), sig = Buffer.from(tail.get("signature"), "base64url");
  // Google توقّع النص بعد فك ترميزه، فنقبل الصيغتين
  const forms = [content];
  try { forms.push(decodeURIComponent(content)); } catch { /* ترميز غير صالح: تكفي الصيغة الخام */ }
  if (!forms.some((f) => crypto.verify("sha256", Buffer.from(f), pem, sig))) return null;
  const signed = new URLSearchParams(content);
  // حقل مكرر يعني محاولة تلاعب
  const one = (k) => { const v = signed.getAll(k); return v.length === 1 && /^[\w-]+$/.test(v[0]) ? v[0] : undefined; };
  return { uid: one("user_id"), id: one("transaction_id"), unit: one("ad_unit") };
}

module.exports = { take, left, refund, validate, verifyReward, day, FREE_PER_DAY, TEXT_PER_DAY };
