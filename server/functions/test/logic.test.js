const test = require("node:test"), assert = require("node:assert"), crypto = require("node:crypto");
const { take, left, refund, validate, verifyReward, day, FREE_PER_DAY, TEXT_PER_DAY } = require("../logic");
const T = Date.UTC(2026, 11, 23, 10);

test("عشرة تحليلات يوميًا ثم رصيد الإعلان ثم المنع", () => {
  let u = { bonus: 1 };
  for (let i = 0; i < FREE_PER_DAY; i++) assert.equal((u = take(u, T, true)).last, "free");
  assert.equal((u = take(u, T, true)).last, "bonus");
  assert.equal(take(u, T, true), null);
  assert.equal(take(u, T + 86400000, true).images, 1);
});
test("الملخص لا يُحسب من العشرة وله سقف", () => {
  let u = take({}, T, false);
  assert.equal(u.images, 0);
  for (let i = 1; i < TEXT_PER_DAY; i++) u = take(u, T, false);
  assert.equal(take(u, T, false), null);
});
test("المتبقي يشمل رصيد الإعلان ويتجدد كل يوم", () => {
  assert.equal(left({}, T), 10);
  const u = take({ bonus: 2 }, T, true);
  assert.equal(left(u, T), 11);
  assert.equal(left(u, T + 86400000), 12);
  assert.equal(left(take(u, T, false), T), 11);
});
test("الفشل يعيد الرصيد نفسه", () => {
  const u = take({}, T, true);
  assert.equal(refund(u, "free", day(T)).images, 0);
  assert.equal(refund({ ...u, bonus: 0 }, "bonus", day(T)).bonus, 1);
  assert.equal(refund({ day: "2026-12-24", images: 0 }, "free", day(T)).images, 0);
});
test("الطلبات غير الصالحة تُرفض", () => {
  assert.ok(validate({ prompt: "x", image: "QUJD" }));
  for (const b of [null, {}, { prompt: " " }, { prompt: "x", image: "" }, { prompt: "x", image: "<a>" }, { prompt: "x", image: 5 }, { prompt: "x".repeat(30001) }]) assert.ok(!validate(b));
});
test("المكافأة تُقبل بتوقيع صحيح فقط", () => {
  const { privateKey, publicKey } = crypto.generateKeyPairSync("ec", { namedCurve: "P-256" });
  const keys = { 7: publicKey.export({ type: "spki", format: "pem" }) };
  const msg = "ad_unit=55&transaction_id=ab12&user_id=u1";
  const sig = crypto.sign("sha256", Buffer.from(msg), privateKey).toString("base64url");
  assert.deepEqual(verifyReward(`${msg}&signature=${sig}&key_id=7`, keys), { uid: "u1", id: "ab12", unit: "55" });
  assert.equal(verifyReward(`${msg.replace("u1", "u2")}&signature=${sig}&key_id=7`, keys), null);
  assert.equal(verifyReward(`${msg}&signature=${sig}&key_id=8`, keys), null);
  assert.equal(verifyReward("", keys), null);
  const sign = (m) => crypto.sign("sha256", Buffer.from(m), privateKey).toString("base64url");
  const plain = "ad_unit=55&reward_item=تحليل&transaction_id=t9&user_id=u1", enc = encodeURI(plain);
  assert.equal(verifyReward(`${enc}&signature=${sign(plain)}&key_id=7`, keys).id, "t9");
  const probe = "ad_unit=1&transaction_id=x1";
  assert.equal(verifyReward(`${probe}&signature=${sign(probe)}&key_id=7`, keys).uid, undefined);
  const twice = "ad_unit=55&transaction_id=a&transaction_id=b&user_id=u1";
  assert.equal(verifyReward(`${twice}&signature=${sign(twice)}&key_id=7`, keys).id, undefined);
});
