// What is really run and filmed for chapter 01, in order. The app is the quickstart's compose stack, started
// from this checkout with this chapter's GitOps overlay (see README "Chapter 01"):
//   cd deploy/compose && docker compose -p baton-video -f compose.yaml \
//     -f ../../media/video-series/chapters/01/compose.gitops.yaml up -d --build
// Sign-in: dev / dev, off camera. The chat model is the one seeded from .env (BATON_SEED_LLM_*): Claude Haiku
// 5.5 through the Anthropic API for this chapter, labelled on screen. Answers are real; a wrong one is re-shot.
import { chromium } from 'playwright';
import { spawnSync } from 'node:child_process';
import { resolve } from 'node:path';

const PROJECT = process.env.COMPOSE_PROJECT || 'baton-video';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Keycloak sign-in as dev/dev in a throwaway browser; the session is kept in build/ (git-ignored), never printed. */
async function signIn(base, file) {
  const b = await chromium.launch();
  const ctx = await b.newContext({ viewport: { width: 1440, height: 810 } });
  const p = await ctx.newPage();
  await p.goto(base + '/');
  await p.locator('#username').waitFor({ timeout: 60000 });
  await p.fill('#username', 'dev'); await p.fill('#password', 'dev'); await p.click('#kc-login');
  await p.waitForURL((u) => u.toString().startsWith(base), { timeout: 60000 });
  await p.waitForTimeout(2000);
  await ctx.storageState({ path: file });
  await b.close();
  return file;
}

/** Off camera, before the chat take: the day's token usage back to zero, so the budget is not spent yet. */
function resetUsage() {
  const r = spawnSync('docker', ['exec', `${PROJECT}-postgres-1`, 'psql', '-U', 'baton', '-d', 'baton', '-qc', 'delete from token_usage'], { encoding: 'utf8' });
  if (r.status !== 0) throw new Error('reset usage: ' + r.stderr);
  console.log('token usage reset (off camera)');
}

export async function run(c) {
  process.env.REC_T0 = new Date().toISOString();   // the chat shows message times: film at the real time
  const only = process.env.ONLY ? new Set(process.env.ONLY.split(',')) : null;
  const want = (id) => !only || only.has(id);

  // gitops: the real files and what the control plane logged when it read them at start-up
  c.term('ls', 'ls catalogue', { cwd: 'media/video-series/chapters/01' });
  c.term('sync', `docker compose -p ${PROJECT} logs control-plane | grep -o 'GitOps re.*'`, { cwd: 'deploy/compose' });

  const state = await signIn(c.base, resolve(c.build, 'auth-state.json'));
  const VIEW = { viewport: { w: 1440, h: 810 }, scale: 2, context: { storageState: state } };
  const chatIcon = { x: 107, y: 354 };
  /** Film frames while real replies arrive, until `done` (or `max` frames). */
  const waitFor = async (s, done, max = 600) => { for (let i = 0; i < max && !(await done()); i += 4) await s.settleFrames(4); };

  // agents: the list, the seeded assistant, its tools, Preview resolved configuration.
  await c.shot('agents', c.open('/agents', 'text=Assistant'), async (s) => {
    const p = s.page;
    await s.cameraNow('full');
    await s.moveTo({ x: 900, y: 500 }, 0.01);
    await s.hold(0.8);
    await s.untilCue(1, -1.4);
    await s.click(p.getByText('Assistant', { exact: true }).first(), { dur: 0.7 });
    await s.settleFrames(20);
    await s.camera([p.getByText('Model', { exact: true }).first(), p.getByText('System prompt', { exact: true }).first()], { pad: 150, dur: 1.0 });
    await s.untilCue(2, -1.0);
    await s.camera('full', { dur: 0.6 });
    await s.click(p.getByText('Tools and sources', { exact: true }).last(), { dur: 0.6 });
    await s.settleFrames(16);
    await s.camera([p.getByText('MCP servers', { exact: true }).last(), p.getByText('Baton documentation').first()], { pad: 110, dur: 1.0 });
    await s.untilCue(3, -1.6);
    await s.camera('full', { dur: 0.6 });
    await s.click(p.getByText('Agent', { exact: true }).last(), { dur: 0.5 });
    await s.settleFrames(10);
    await s.click(p.getByRole('button', { name: 'More actions' }).first(), { dur: 0.6 });
    await s.settleFrames(8);
    await s.click(p.getByText('Preview resolved configuration').last(), { dur: 0.6 });
    await s.settleFrames(14);
    await s.camera(p.locator('vaadin-notification-card').first(), { pad: 50, dur: 0.9 });
    await s.park(0.6);
  }, VIEW);

  // chat: the panel, a real question, the documentation search and the real answer (the wait sped up).
  if (want('chat')) resetUsage();
  await c.shot('chat', c.open('/agents', 'text=Assistant'), async (s) => {
    const p = s.page;
    await s.cameraNow('full');
    await s.hold(0.6);
    await s.click(chatIcon, { dur: 0.7 });
    await s.settleFrames(16);
    await s.camera({ x: 240, y: 20, width: 480, height: 770 }, { dur: 0.8, pad: 20 });
    await s.click(p.getByPlaceholder('Write a message').first(), { dur: 0.6 });
    await s.type('What happens when a budget is spent?');
    await s.hold(0.3);
    await s.press('Enter');
    await waitFor(s, async () => (await p.getByText(/^\s*in \d+\s*$/).count()) > 0);
    await s.settleFrames(6);
    await s.untilCue(2, -0.4);
    await s.camera({ x: 250, y: 90, width: 460, height: 360 }, { dur: 1.0, pad: 20 });
    await s.untilCue(3, -0.6);
    await s.camera({ x: 250, y: 430, width: 460, height: 360 }, { dur: 1.0, pad: 20 });
    await s.park(0.5);
  }, VIEW);

  // route: Routes → Travellers (role traveller → the travel assistant).
  await c.shot('route', c.open('/routes', 'text=Travellers'), async (s) => {
    const p = s.page;
    await s.cameraNow('full');
    await s.moveTo({ x: 900, y: 500 }, 0.01);
    await s.untilCue(1, -1.2);
    await s.click(p.getByText('Travellers', { exact: true }).first(), { dur: 0.7 });
    await s.settleFrames(20);
    await s.camera([p.getByText('Role', { exact: true }).first(), p.getByText('traveller', { exact: true }).first(), p.getByText('Travel assistant').first()], { pad: 90, dur: 1.0 });
    await s.untilCue(2, 0.2);
    await s.camera([p.getByText('Tenant', { exact: true }).first(), p.getByText('Channel', { exact: true }).first()], { pad: 90, dur: 1.0 });
    await s.untilCue(2, 4.2);
    await s.camera('full', { dur: 0.6 });
    await s.click(p.getByText('Guardrails', { exact: true }).last(), { dur: 0.6 });
    await s.settleFrames(16);
    await s.untilCue(3, -0.3);
    await s.camera('full', { dur: 0.8 });
    await s.park(0.6);
  }, VIEW);

  // budget: Budgets → Assistant, per day (5000 tokens); the next prompt, refused for real.
  await c.shot('budget', c.open('/budgets', 'text=Assistant, per day'), async (s) => {
    const p = s.page;
    await s.cameraNow('full');
    await s.moveTo({ x: 900, y: 500 }, 0.01);
    await s.hold(1.0);
    await s.click(p.getByText('Assistant, per day', { exact: true }).first(), { dur: 0.7 });
    await s.settleFrames(20);
    await s.camera([p.getByText('Scope', { exact: true }).first(), p.getByText('Limit tokens', { exact: true }).first(), p.getByText('5000', { exact: true }).first()], { pad: 110, dur: 1.0 });
    await s.untilCue(2, -4.6);
    await s.camera('full', { dur: 0.6 });
    await s.click(chatIcon, { dur: 0.6 });
    await s.settleFrames(14);
    await s.click(p.getByPlaceholder('Write a message').first(), { dur: 0.5 });
    await s.type('And what is a route?');
    await s.press('Enter');
    await waitFor(s, async () => (await p.getByText(/is spent/).count()) > 0, 300);
    await s.settleFrames(4);
    await s.camera(p.getByText(/is spent/).first(), { pad: 70, dur: 0.9 });
    await s.park(0.5);
  }, VIEW);
  await sleep(10);
}
