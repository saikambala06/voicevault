// Usage: npm run reset-password -- you@example.com "new password"
import { hashPassword } from '../src/auth.js';
import { closeDb, getDb } from '../src/db.js';

const [email, password] = process.argv.slice(2);
if (!email || !password || password.length < 8) {
  console.error('Usage: npm run reset-password -- you@example.com "new password (8+ characters)"');
  process.exit(1);
}
const db = await getDb();
const { matchedCount } = await db.users.updateOne(
  { email: email.trim().toLowerCase() },
  { $set: { password: await hashPassword(password) }, $inc: { tokenVersion: 1 } },
);
console.log(matchedCount ? 'Password changed. Sign in again on every phone.' : 'No account uses that email.');
await closeDb();
