import { defineConfig } from 'vitest/config';

// Tests hit a real Postgres (app_test), not mocks: SQL is the thing most likely to be wrong.
// Set before anything imports src/config.ts; dotenv never overrides existing env vars.
process.env.DATABASE_URL = process.env.TEST_DATABASE_URL ?? 'postgres://app:app@localhost:5433/app_test';
process.env.NODE_ENV = 'test';

export default defineConfig({
  test: {
    globalSetup: ['./test/global-setup.ts'],
    fileParallelism: false, // test files share one database
  },
});
