// Local test runner, no MongoDB installation needed: starts a throwaway in-memory
// MongoDB (dev dependency, downloaded once on first run), then imports every test
// file in this same process. Exit status follows the test results.
// The in-memory server is only for tests; run the app itself against a real database.
import { MongoMemoryServer } from 'mongodb-memory-server';

console.log('Starting a disposable in-memory MongoDB (first run may download it)...');
const mongod = await MongoMemoryServer.create({ instance: { port: 27017, ip: '127.0.0.1' } });
console.log('Ready:', mongod.getUri());
process.env.MONGODB_URI = 'mongodb://127.0.0.1:27017';
process.env.MONGODB_DB = 'voicevault_test';

await import('./test/ai.test.js');
await import('./test/assistant.test.js');
await import('./test/deep-search.test.js');
await import('./test/voice.test.js');
await import('./test/api.test.js');

// Safety net if a test hangs: exit with whatever status the runner recorded.
setTimeout(() => process.exit(process.exitCode), 120_000).unref();
