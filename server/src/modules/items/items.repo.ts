import { pool, type Queryable } from '../../db';
import type { CreateItemInput, ItemStatus, ListItemsQuery, UpdateItemInput } from './items.schema';

export interface Item {
  id: string;
  name: string;
  description: string | null;
  status: ItemStatus;
  created_at: Date;
  updated_at: Date;
}

const COLUMNS = 'id, name, description, status, created_at, updated_at';
// Allowlist of columns a PATCH may touch. Column names can't be parameterized,
// so never build SQL identifiers from raw request keys.
const UPDATABLE = ['name', 'description', 'status'] as const;

/** Escape LIKE wildcards so a search for "50%" matches literally. */
const likeEscape = (s: string) => s.replace(/[\\%_]/g, '\\$&');

// Every function takes an optional `db` so it can join a transaction (withTransaction).

export async function listItems(f: ListItemsQuery, db: Queryable = pool) {
  const where: string[] = [];
  const params: unknown[] = [];
  if (f.q) {
    params.push(`%${likeEscape(f.q)}%`);
    where.push(`(name ILIKE $${params.length} OR description ILIKE $${params.length})`);
  }
  if (f.status) {
    params.push(f.status);
    where.push(`status = $${params.length}`);
  }
  const whereSql = where.length ? `WHERE ${where.join(' AND ')}` : '';

  const [rows, count] = await Promise.all([
    db.query<Item>(
      `SELECT ${COLUMNS} FROM items ${whereSql}
       ORDER BY created_at DESC, id
       LIMIT $${params.length + 1} OFFSET $${params.length + 2}`,
      [...params, f.limit, f.offset],
    ),
    db.query<{ total: number }>(`SELECT count(*)::int AS total FROM items ${whereSql}`, params),
  ]);
  return { data: rows.rows, total: count.rows[0]?.total ?? 0, limit: f.limit, offset: f.offset };
}

export async function getItem(id: string, db: Queryable = pool): Promise<Item | null> {
  const { rows } = await db.query<Item>(`SELECT ${COLUMNS} FROM items WHERE id = $1`, [id]);
  return rows[0] ?? null;
}

export async function createItem(input: CreateItemInput, db: Queryable = pool): Promise<Item> {
  const { rows } = await db.query<Item>(
    `INSERT INTO items (name, description, status)
     VALUES ($1, $2, COALESCE($3, 'todo'))
     RETURNING ${COLUMNS}`,
    [input.name, input.description ?? null, input.status ?? null],
  );
  return rows[0]!;
}

export async function updateItem(id: string, patch: UpdateItemInput, db: Queryable = pool): Promise<Item | null> {
  const sets: string[] = [];
  const params: unknown[] = [id];
  for (const col of UPDATABLE) {
    if (patch[col] !== undefined) {
      params.push(patch[col]);
      sets.push(`${col} = $${params.length}`);
    }
  }
  if (sets.length === 0) return getItem(id, db);
  const { rows } = await db.query<Item>(
    `UPDATE items SET ${sets.join(', ')} WHERE id = $1 RETURNING ${COLUMNS}`,
    params,
  );
  return rows[0] ?? null;
}

export async function deleteItem(id: string, db: Queryable = pool): Promise<boolean> {
  const { rowCount } = await db.query('DELETE FROM items WHERE id = $1', [id]);
  return (rowCount ?? 0) > 0;
}
