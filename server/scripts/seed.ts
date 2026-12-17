import { pool, withTransaction } from '../src/db';
import { createItem } from '../src/modules/items/items.repo';

// Idempotent-ish: only seeds an empty table, so it is safe to re-run.
async function main() {
  const { rows } = await pool.query<{ n: number }>('SELECT count(*)::int AS n FROM items');
  if ((rows[0]?.n ?? 0) > 0) {
    console.log('items already present, skipping seed');
    return;
  }
  await withTransaction(async (tx) => {
    await createItem({ name: 'Set up the project', status: 'done', description: 'Docker, Postgres, API, UI' }, tx);
    await createItem({ name: 'Understand the business problem', status: 'in_progress' }, tx);
    await createItem({ name: 'Ship the demo', description: 'CRUD end to end' }, tx);
  });
  console.log('seeded 3 items');
}

main()
  .catch((err) => {
    console.error(err);
    process.exitCode = 1;
  })
  .finally(() => pool.end());
