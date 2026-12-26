import express from 'express';
import { authRoutes, requireUser, signupState } from './auth.js';
import { assistantRoutes } from './assistant.js';
import { getDb } from './db.js';
import { ApiError, explainMongoError } from './errors.js';
import { fileRoutes } from './files.js';
import { folderRoutes } from './folders.js';
import { searchRoutes } from './search.js';
import { statusPage } from './status-page.js';
import { uploadRoutes } from './uploads.js';

const app = express();
app.disable('x-powered-by');
app.disable('etag');
app.use(express.json({ limit: '1mb' }));

app.get('/', (_req, res) => { res.type('html').send(statusPage); });

/** Always answers 200, so the app and the status page can show what still needs fixing. */
app.get('/api/health', async (_req, res) => {
  res.set('Cache-Control', 'no-store');
  try {
    res.json({ app: 'voicevault', ready: true, ...(await signupState(await getDb())) });
  } catch (err) {
    const known = err instanceof ApiError ? err : explainMongoError(err);
    if (!known) console.error(err);
    res.json({
      app: 'voicevault',
      ready: false,
      problem: known?.code ?? 'db_error',
      help: known?.message ?? 'MongoDB returned an unexpected error. Check the function logs in Vercel.',
    });
  }
});

app.use('/api', authRoutes);
app.use('/api', requireUser, folderRoutes, uploadRoutes, fileRoutes, searchRoutes, assistantRoutes);
app.use('/api', () => { throw new ApiError(404, 'not_found', 'Unknown address'); });

app.use((err, req, res, next) => {
  if (res.headersSent) return next(err);
  let known = err instanceof ApiError ? err : explainMongoError(err);
  if (!known && err.status >= 400 && err.status < 500) known = new ApiError(err.status, err.type ?? 'bad_request', err.message);
  if (!known) console.error(req.method, req.path, err);
  res
    .status(known?.status ?? 500)
    .json({ error: { code: known?.code ?? 'server_error', message: known?.message ?? 'Something went wrong on the server. Try again.' } });
});

export default app;
