import express from 'express';
import { config } from './config';
import { pool } from './db';
import { errorHandler, notFoundHandler } from './middleware/error';
import { itemsRouter } from './modules/items/items.routes';
import { getRedis } from './redis';

export function createApp() {
  const app = express();
  app.disable('x-powered-by');
  app.use(express.json({ limit: '1mb' }));

  if (config.nodeEnv !== 'test') {
    app.use((req, res, next) => {
      const start = performance.now();
      res.on('finish', () =>
        console.log(`${req.method} ${req.originalUrl} ${res.statusCode} ${(performance.now() - start).toFixed(1)}ms`),
      );
      next();
    });
  }

  app.get('/api/health', async (_req, res) => {
    const check = async (fn: () => Promise<unknown>) => {
      try {
        await fn();
        return 'ok';
      } catch (e) {
        return `error: ${(e as Error).message}`;
      }
    };
    const [db, redis] = await Promise.all([check(() => pool.query('SELECT 1')), check(() => getRedis().ping())]);
    res.status(db === 'ok' ? 200 : 503).json({ status: db === 'ok' ? 'ok' : 'degraded', db, redis });
  });

  // Register new resources here.
  app.use('/api/items', itemsRouter);

  app.use(notFoundHandler);
  app.use(errorHandler);
  return app;
}
