import type { ErrorRequestHandler, RequestHandler } from 'express';
import { ZodError } from 'zod';
import { HttpError } from '../errors';

// Postgres error codes -> HTTP. Let the DB enforce invariants (unique, FK, CHECK)
// and translate here, instead of racy "check then insert" logic in app code.
const PG_ERRORS: Record<string, [number, string]> = {
  '23505': [409, 'Conflict: a record with this value already exists'],
  '23503': [409, 'Conflict: related record is missing or still referenced'],
  '23514': [400, 'Value violates a check constraint'],
  '23502': [400, 'Missing required field'],
  '22P02': [400, 'Invalid input syntax'],
  '40001': [409, 'Concurrent update conflict, please retry'],
};

export const notFoundHandler: RequestHandler = (req, res) => {
  res.status(404).json({ error: `Route not found: ${req.method} ${req.path}` });
};

export const errorHandler: ErrorRequestHandler = (err, _req, res, _next) => {
  if (err instanceof ZodError) {
    res.status(400).json({ error: 'Validation failed', details: err.issues });
  } else if (err instanceof HttpError) {
    res.status(err.status).json({ error: err.message, details: err.details });
  } else if (typeof err?.code === 'string' && PG_ERRORS[err.code]) {
    const [status, message] = PG_ERRORS[err.code]!;
    res.status(status).json({ error: message, details: err.detail ?? err.constraint });
  } else if (err?.type === 'entity.parse.failed') {
    res.status(400).json({ error: 'Malformed JSON body' });
  } else {
    console.error(err);
    res.status(500).json({ error: 'Internal server error' });
  }
};
