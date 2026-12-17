# Interview project

Default stack: Java 21+ / Spring Boot 3.5, Spring JDBC, Flyway, PostgreSQL; React/TypeScript/Vite/TanStack Query.
Use backend/ for all new backend work. server/ is the preserved legacy Express reference.
Read README.md for commands and architecture. Run npm run check after meaningful changes.
Keep changes small and explainable. Validate request bodies and bind every SQL value.
Add new numbered Flyway migrations instead of editing applied migrations.
Use DB constraints for business invariants and @Transactional for multi-step writes.
Tests must use loop_java_test, never the development database. Do not reset data without explicit instruction.
Do not introduce Redis, authentication frameworks or extra infrastructure until the business problem needs them.
