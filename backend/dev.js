// Runs the API on your computer. Vercel does not use this file; it runs src/index.js directly.
import app from './src/index.js';

const port = Number(process.env.PORT) || 3000;
app.listen(port, '0.0.0.0', () => console.log(`VoiceVault server: http://localhost:${port}`));
