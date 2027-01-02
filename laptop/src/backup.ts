import { scryptSync, randomBytes, createCipheriv, createDecipheriv } from 'node:crypto';
import { readFileSync, writeFileSync, existsSync, unlinkSync } from 'node:fs';
import { check } from './budget.ts';
import { Store } from './store.ts';
import { forgetDashboards } from './dashboard-sessions.ts';

const signature = Buffer.from('TTB1');
function key(passphrase: string, salt: Buffer) {
  check(passphrase.length >= 16, 'Use a backup passphrase of at least 16 characters');
  return scryptSync(passphrase, salt, 32, { N: 65536, r: 8, p: 1, maxmem: 128 * 1024 * 1024 });
}
// Run on a consistent SQLite copy produced by backup(), not a live database.
export function seal(data: Buffer, passphrase: string) {
  const salt = randomBytes(16),
    iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key(passphrase, salt), iv);
  cipher.setAAD(signature);
  const encrypted = Buffer.concat([cipher.update(data), cipher.final()]);
  return Buffer.concat([signature, salt, iv, cipher.getAuthTag(), encrypted]);
}
export function restore(source: string, dest: string, passphrase: string) {
  check(!existsSync(dest), 'Restore to a new file');
  const data = readFileSync(source);
  check(data.length > 48 && data.subarray(0, 4).equals(signature), 'Unknown backup format');
  const cipher = createDecipheriv(
    'aes-256-gcm',
    key(passphrase, data.subarray(4, 20)),
    data.subarray(20, 32),
  );
  cipher.setAAD(signature);
  cipher.setAuthTag(data.subarray(32, 48));
  const plain = Buffer.concat([cipher.update(data.subarray(48)), cipher.final()]);
  check(plain.subarray(0, 16).toString() === 'SQLite format 3\0', 'Invalid backup');
  writeFileSync(dest, plain, { flag: 'wx', mode: 0o600 });
  try {
    const db = new Store(dest);
    try {
      check(
        db.db.prepare('PRAGMA integrity_check').get()?.integrity_check === 'ok',
        'Backup failed integrity check',
      );
      db.entries();
      // A recovered budget must not inherit remembered browsers or pending approvals.
      forgetDashboards(db);
    } finally {
      db.close();
    }
  } catch (e) {
    unlinkSync(dest);
    throw e;
  }
}
