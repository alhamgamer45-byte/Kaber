import { loadConfig } from './config/config.ts';
import { createApp } from './routes/app.ts';

const config = loadConfig();
const server = createApp(config);
server.requestTimeout = 120_000;
server.listen(config.port, config.host, () => console.log(`Kabir backend listening on ${config.host}:${config.port}`));
