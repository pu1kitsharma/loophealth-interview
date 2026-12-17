import { pool } from '../src/db';
import { runMigrations } from '../src/migrate';

runMigrations(pool)
  .then(() => console.log('migrations up to date'))
  .catch((err) => {
    console.error(err);
    process.exitCode = 1;
  })
  .finally(() => pool.end());
