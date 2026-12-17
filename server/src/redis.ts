import { Redis } from 'ioredis';
import { config } from './config';

// Lazily created so the app (and tests) run fine if nothing uses Redis.
// Typical uses: cache-aside reads, rate limiting (INCR + EXPIRE), idempotency keys, locks (SET NX PX).
let client: Redis | undefined;

export function getRedis(): Redis {
  if (!client) {
    client = new Redis(config.redisUrl, { maxRetriesPerRequest: 2 });
    client.on('error', (err) => console.error('[redis]', err.message));
  }
  return client;
}

export async function closeRedis(): Promise<void> {
  if (client) {
    await client.quit().catch(() => {});
    client = undefined;
  }
}
