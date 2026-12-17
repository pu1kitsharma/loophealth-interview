import pg from 'pg';
import { runMigrations } from '../src/migrate';

export default async function setup() {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  try {
    await runMigrations(pool, () => {});
  } finally {
    await pool.end();
  }
}
