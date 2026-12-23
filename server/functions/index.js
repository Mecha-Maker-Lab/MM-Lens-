// خادم MM Lens المجاني: يخفي مفتاح النموذج ويحسب الحد اليومي. لا يحفظ الصور ولا الردود ولا يسجلها.
const { onRequest } = require("firebase-functions/v2/https");
const { defineSecret, defineString } = require("firebase-functions/params");
const admin = require("firebase-admin");
const { OAuth2Client } = require("google-auth-library");
const { take, left, refund, validate, verifyReward, day } = require("./logic");

admin.initializeApp();
const db = admin.firestore();
const MODEL_KEY = defineSecret("MODEL_API_KEY");
const MODEL_URL = defineString("MODEL_URL", { default: "https://openrouter.ai/api/v1/chat/completions" });
const MODEL_ID = defineString("MODEL_ID", { default: "openrouter/free" });
const CLIENT_ID = defineString("GOOGLE_WEB_CLIENT_ID");
const AD_UNIT = defineString("REWARDED_AD_UNIT"); // الرقم الأخير من معرّف الوحدة الإعلانية
const google = new OAuth2Client();

async function userOf(req) {
  const token = (req.get("authorization") || "").replace(/^Bearer /, "");
  try {
    return (await google.verifyIdToken({ idToken: token, audience: CLIENT_ID.value() })).getPayload().sub;
  } catch { return null; }
}

/** معاملة ذرّية: طلبان متزامنان عند آخر رصيد يمر منهما واحد فقط. */
const change = (uid, fn) => db.runTransaction(async (t) => {
  const ref = db.doc(`users/${uid}`);
  const next = fn((await t.get(ref)).data() || {});
  if (next) t.set(ref, next);
  return next;
});

async function askModel(prompt, image) {
  const content = [{ type: "text", text: prompt }];
  if (image) content.push({ type: "image_url", image_url: { url: `data:image/jpeg;base64,${image}` } });
  const r = await fetch(MODEL_URL.value(), {
    method: "POST", signal: AbortSignal.timeout(80_000),
    headers: { authorization: `Bearer ${MODEL_KEY.value()}`, "content-type": "application/json" },
    body: JSON.stringify({ model: MODEL_ID.value(), messages: [{ role: "user", content }] }),
  });
  if (!r.ok) throw Object.assign(new Error(`model ${r.status}`), { busy: [402, 429, 503].includes(r.status) });
  const text = (await r.json()).choices?.[0]?.message?.content;
  if (!text) throw new Error("empty reply");
  return text;
}

let keys = {}, keysAt = 0;
async function rewardKeys() {
  if (Date.now() - keysAt > 12 * 3600_000) {
    const list = (await (await fetch("https://www.gstatic.com/admob/reward/verifier-keys.json")).json()).keys;
    keys = Object.fromEntries(list.map((k) => [String(k.keyId), k.pem]));
    keysAt = Date.now();
  }
  return keys;
}

exports.api = onRequest({ secrets: [MODEL_KEY], timeoutSeconds: 90, memory: "512MiB", maxInstances: 10 }, async (req, res) => {
  if (req.path === "/reward" && req.method === "GET") {
    const reward = verifyReward(req.originalUrl.split("?")[1] || "", await rewardKeys());
    if (!reward) return res.status(403).end();
    // فحص الرابط من لوحة AdMob يحتاج ردًا ناجحًا، دون إضافة رصيد
    if (!reward.uid || !reward.id || reward.unit !== AD_UNIT.value()) return res.status(200).end();
    await db.runTransaction(async (t) => {
      const once = db.doc(`rewards/${reward.id}`), user = db.doc(`users/${reward.uid}`);
      if ((await t.get(once)).exists) return; // إشعار مكرر
      const u = (await t.get(user)).data() || {};
      t.set(once, { at: Date.now() });
      t.set(user, { ...u, bonus: (u.bonus || 0) + 1 });
    });
    return res.status(200).end();
  }
  const uid = await userOf(req);
  if (!uid) return res.status(401).json({ error: "sign_in" });
  if (req.path === "/me" && req.method === "GET") {
    const u = (await db.doc(`users/${uid}`).get()).data() || {};
    return res.json({ uid, left: left(u, Date.now()) });
  }
  if (req.path !== "/analyze" || req.method !== "POST") return res.status(404).end();
  if (!validate(req.body)) return res.status(400).json({ error: "bad_request" });
  const now = Date.now();
  const held = await change(uid, (u) => take(u, now, req.body.image !== undefined));
  if (!held) return res.status(402).json(req.body.image === undefined ? { error: "quota" } : { error: "quota", left: 0 });
  try {
    return res.json({ text: await askModel(req.body.prompt, req.body.image), left: left(held, now) });
  } catch (e) {
    await change(uid, (u) => refund(u, held.last, day(now)));
    console.error(e.message);
    return res.status(e.busy ? 503 : 502).json({ error: "model" });
  }
});
