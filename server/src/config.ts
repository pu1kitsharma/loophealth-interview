import 'dotenv/config';

function int(value: string | undefined, fallback: number): number {
  const n = Number(value);
  return value && Number.isInteger(n) ? n : fallback;
}

export const config = {
  port: int(process.env.PORT, 4000),
  databaseUrl: process.env.DATABASE_URL ?? 'postgres://app:app@localhost:5433/app',
  redisUrl: process.env.REDIS_URL ?? 'redis://localhost:6380',
  nodeEnv: process.env.NODE_ENV ?? 'development',
} as const;
