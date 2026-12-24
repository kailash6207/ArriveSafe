import { readFileSync } from "node:fs";
import bcrypt from "bcryptjs";

const password = readFileSync(0, "utf8").replace(/\r?\n$/, "");
if (!password || password.includes("\0") || bcrypt.truncates(password)) {
  console.error("Provide a password of 1–72 UTF-8 bytes on stdin.");
  process.exitCode = 1;
} else {
  console.log(await bcrypt.hash(password, 12));
}
