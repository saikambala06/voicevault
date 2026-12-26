// Shown when someone opens the server address in a browser. It lives in the app rather than in public/
// because Vercel sends every request through "/", and a static index.html there would hide the API.
export const statusPage = String.raw`<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>VoiceVault server</title>
<style>
  :root { color-scheme: light dark; --bg: #eef3f1; --card: #fff; --text: #13231f; --soft: #52655f; --line: #d5dfdb; --brand: #0b5d51; --on-brand: #fff; --good: #0b7a4b; --bad: #b3261e; }
  @media (prefers-color-scheme: dark) { :root { --bg: #0c1614; --card: #14211e; --text: #e4eeea; --soft: #9db1aa; --line: #2a3b36; --brand: #7fd6c4; --on-brand: #00382f; --good: #6fdca4; --bad: #ffb4ab; } }
  * { box-sizing: border-box; }
  body { margin: 0; min-height: 100vh; display: grid; place-items: center; padding: 24px; background: var(--bg); color: var(--text); font: 16px/1.5 system-ui, sans-serif; }
  main { width: 100%; max-width: 440px; background: var(--card); border: 1px solid var(--line); border-radius: 20px; padding: 28px; }
  h1 { margin: 0 0 20px; font-size: 22px; }
  dl { margin: 0; }
  dl div { display: flex; justify-content: space-between; gap: 16px; padding: 12px 0; border-top: 1px solid var(--line); }
  dt { color: var(--soft); }
  dd { margin: 0; font-weight: 600; text-align: right; }
  .good { color: var(--good); } .bad { color: var(--bad); }
  #help { margin: 4px 0 0; padding: 12px 14px; border-radius: 12px; background: color-mix(in srgb, var(--bad) 10%, transparent); }
  #connect { border-top: 1px solid var(--line); padding-top: 16px; }
  #connect p { margin: 0 0 8px; color: var(--soft); }
  code { display: block; padding: 12px 14px; border: 1px solid var(--line); border-radius: 12px; overflow-wrap: anywhere; user-select: all; font: 15px/1.4 ui-monospace, monospace; }
  a.button { display: block; margin-top: 16px; padding: 13px; border-radius: 12px; background: var(--brand); color: var(--on-brand); text-align: center; text-decoration: none; font-weight: 600; }
  a.button:focus-visible { outline: 3px solid var(--text); outline-offset: 2px; }
  [hidden] { display: none; }
</style>
</head>
<body>
<main>
  <h1>VoiceVault server</h1>
  <dl aria-live="polite">
    <div><dt>Server</dt><dd id="server">Checking…</dd></div>
    <div><dt>MongoDB</dt><dd id="db">Checking…</dd></div>
    <div id="ownerRow" hidden><dt>Owner account</dt><dd id="owner"></dd></div>
  </dl>
  <p id="help" hidden></p>
  <section id="connect" hidden>
    <p>Type this address in the app, or open this page on your phone and tap the button.</p>
    <code id="address"></code>
    <a class="button" id="open">Open in the VoiceVault app</a>
  </section>
</main>
<script>
  const $ = (id) => document.getElementById(id);
  const show = (id, text, state) => { $(id).textContent = text; $(id).className = state; };
  (async () => {
    let health;
    try {
      health = await (await fetch('/api/health')).json();
      show('server', 'Running', 'good');
    } catch {
      show('server', 'Not answering', 'bad');
      show('db', 'Unknown', '');
      $('help').textContent = 'The API did not answer. Open the project in Vercel and check the latest deployment and its logs.';
      $('help').hidden = false;
      return;
    }
    if (!health.ready) {
      show('db', 'Not connected', 'bad');
      $('help').textContent = health.help;
      $('help').hidden = false;
      return;
    }
    show('db', 'Connected', 'good');
    show('owner', health.hasOwner ? 'Created' : 'Not created yet. Sign up in the app now.', health.hasOwner ? 'good' : 'bad');
    $('ownerRow').hidden = false;
    $('address').textContent = location.origin;
    $('open').href = 'voicevault://connect?server=' + encodeURIComponent(location.origin);
    $('connect').hidden = false;
  })();
</script>
</body>
</html>
`;
