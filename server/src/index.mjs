import { createCompanyGuardServer } from './app.mjs';

const port = Number(process.env.PORT || 8080);
const host = process.env.HOST || '127.0.0.1';
const { server, close } = createCompanyGuardServer();

server.listen(port, host, () => {
  console.log(`COMPANY GUARD API démarrée sur http://${host}:${port}`);
});

for (const sig of ['SIGINT', 'SIGTERM']) {
  process.on(sig, async () => {
    console.log(`Arrêt gracieux (${sig})...`);
    await close();
    process.exit(0);
  });
}
