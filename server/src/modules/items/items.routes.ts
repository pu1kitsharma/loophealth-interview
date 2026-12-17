import { Router } from 'express';
import { notFound } from '../../errors';
import * as repo from './items.repo';
import { createItemSchema, idParamSchema, listItemsQuerySchema, updateItemSchema } from './items.schema';

// Express 5 forwards rejected promises to the error handler: no try/catch needed.
// Zod .parse() throws ZodError -> 400 via middleware/error.ts.
export const itemsRouter = Router();

itemsRouter.get('/', async (req, res) => {
  const query = listItemsQuerySchema.parse(req.query);
  res.json(await repo.listItems(query));
});

itemsRouter.get('/:id', async (req, res) => {
  const { id } = idParamSchema.parse(req.params);
  const item = await repo.getItem(id);
  if (!item) throw notFound('Item');
  res.json(item);
});

itemsRouter.post('/', async (req, res) => {
  const input = createItemSchema.parse(req.body);
  res.status(201).json(await repo.createItem(input));
});

itemsRouter.patch('/:id', async (req, res) => {
  const { id } = idParamSchema.parse(req.params);
  const patch = updateItemSchema.parse(req.body);
  const item = await repo.updateItem(id, patch);
  if (!item) throw notFound('Item');
  res.json(item);
});

itemsRouter.delete('/:id', async (req, res) => {
  const { id } = idParamSchema.parse(req.params);
  if (!(await repo.deleteItem(id))) throw notFound('Item');
  res.status(204).end();
});
