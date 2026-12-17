import request from 'supertest';
import { afterAll, beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app';
import { pool } from '../src/db';

const app = createApp();

beforeEach(async () => {
  await pool.query('TRUNCATE items');
});

afterAll(async () => {
  await pool.end();
});

describe('items CRUD', () => {
  it('creates, reads, updates, lists and deletes an item', async () => {
    const created = await request(app).post('/api/items').send({ name: '  First  ' }).expect(201);
    expect(created.body).toMatchObject({ name: 'First', status: 'todo', description: null });
    const id = created.body.id;

    await request(app).get(`/api/items/${id}`).expect(200);

    const updated = await request(app).patch(`/api/items/${id}`).send({ status: 'done' }).expect(200);
    expect(updated.body.status).toBe('done');
    expect(new Date(updated.body.updated_at) >= new Date(created.body.updated_at)).toBe(true);

    const list = await request(app).get('/api/items?status=done').expect(200);
    expect(list.body.total).toBe(1);
    expect(list.body.data[0].id).toBe(id);

    await request(app).delete(`/api/items/${id}`).expect(204);
    await request(app).get(`/api/items/${id}`).expect(404);
    await request(app).delete(`/api/items/${id}`).expect(404);
  });

  it('paginates and searches, treating LIKE wildcards literally', async () => {
    for (const name of ['alpha', 'beta', '50% off', 'gamma']) {
      await request(app).post('/api/items').send({ name }).expect(201);
    }
    const page = await request(app).get('/api/items?limit=2&offset=0').expect(200);
    expect(page.body.data).toHaveLength(2);
    expect(page.body.total).toBe(4);

    const search = await request(app).get('/api/items?q=%25').expect(200); // q = "%"
    expect(search.body.data.map((i: { name: string }) => i.name)).toEqual(['50% off']);
  });

  it('rejects invalid input', async () => {
    await request(app).post('/api/items').send({ name: '' }).expect(400);
    await request(app).post('/api/items').send({ name: 'x', status: 'nope' }).expect(400);
    await request(app).patch('/api/items/00000000-0000-4000-8000-000000000000').send({}).expect(400);
    await request(app).get('/api/items/not-a-uuid').expect(400);
    await request(app).get('/api/items?limit=1000').expect(400);
    await request(app)
      .post('/api/items')
      .set('Content-Type', 'application/json')
      .send('{"bad json')
      .expect(400);
  });
});
