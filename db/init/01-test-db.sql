-- Runs once, when the Postgres volume is first created.
-- Separate database so tests can TRUNCATE freely without touching dev data.
CREATE DATABASE app_test;
