import pg from 'pg';

const connectionString = process.env.TEST_DATABASE_URL;
if (!connectionString) throw new Error('TEST_DATABASE_URL is required.');

const client = new pg.Client({ connectionString });
try {
  await client.connect();
  const version = await client.query('SHOW server_version');
  const number = await client.query("SELECT current_setting('server_version_num')::int AS value");
  const value = Number(number.rows[0].value);
  console.log('PostgreSQL server:', version.rows[0].server_version);
  if (value < 160000 || value >= 170000) {
    throw new Error('Expected PostgreSQL 16.x, received server_version_num=' + value);
  }
} finally {
  await client.end();
}
