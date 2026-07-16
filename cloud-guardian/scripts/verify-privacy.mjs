import {readdir, readFile} from "node:fs/promises";

const forbidden = [
  "ShortArray",
  "AudioRecord",
  "audioSamples",
  "pcmSamples",
  "phoneNumber",
  "contacts",
  "latitude",
  "longitude",
  "transcript",
  "smsContent",
];
const files = (await readdir(new URL("../src/", import.meta.url))).filter(name => name.endsWith(".ts"));
const violations = [];
for (const file of files) {
  const text = await readFile(new URL(`../src/${file}`, import.meta.url), "utf8");
  for (const token of forbidden) if (text.includes(token)) violations.push(`${file}: ${token}`);
}
if (violations.length) throw new Error(`Cloud privacy policy failed:\n${violations.join("\n")}`);
console.log(`cloud_privacy_policy_ok files=${files.length}`);
