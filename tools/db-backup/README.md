# The database's nightly copy

Accounts, friends, groups and chats live in one Postgres on a Raspberry Pi. Every night `backup.sh` puts an encrypted copy of it in
our private R2 bucket. (Ski days aren't in the database: the phones send them to R2 themselves, `server/backup.js`.)

- **When:** 03:45 Bucharest time, from root's crontab on the Pi. The scripts are in `/opt/pistio-backup`, copied there by hand: after
  changing them here, copy them again. Log: `/var/log/pistio-db-backup.log`.
- **Checked every night:** the copy is downloaded again, opened, and compared with the original.
- **Kept 30 days.** The server deletes older ones, and emails when there's no new copy or it's suddenly much smaller
  (`server/dbbackup.js`).
- **Left out:** live positions (the privacy page promises there's no history of them) and a cache.
- **Encrypted** for two keys, and either one opens it: one on the Pi (`/etc/pistio-backup/pi.key`), and one on Bogdan's Mac
  (`~/.pistio-backup/mac.key`), for the day the Pi is gone. **If both are lost, so are the copies.** No key is ever in this repository.

## Bringing it back

On any computer with docker, and the four `R2_…` values from the server's settings (or a new R2 token from Cloudflare):

```
docker run -d --name pistio-pg -e POSTGRES_PASSWORD=… postgres:18-alpine
R2_ENDPOINT=… R2_BUCKET=… R2_ACCESS_KEY_ID=… R2_SECRET_ACCESS_KEY=… \
  tools/db-backup/restore.sh ~/.pistio-backup/mac.key ~/.pistio-backup/mac.crt pistio-pg pistio_restored
```

It only makes a new database, never changes an existing one. Accounts deleted after the copy was made are deleted again: the server
leaves a mark for each in R2, a hash and the time. Then give the tables to the server's own database user
(`REASSIGN OWNED` or `ALTER … OWNER`), point the server's `DATABASE_URL` at the new database, and restart it.
