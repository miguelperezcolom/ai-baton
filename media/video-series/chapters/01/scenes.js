// Chapter 01 (Baton in 3 minutes): the problem card, the GitOps files + terminal, and the architecture.
// Facts: doc/src/content/docs/guides/introduction.md ("The problem"), guides/architecture.md (diagram,
// services), guides/gitops.md. The YAML shown is the real files the stack's GitOps read (script.json `codes`).
window.VIEWS = Object.assign(window.VIEWS || {}, {
  /** The questions every agent built in code raises (cues 1–3), and Baton's answer (cue 4). */
  problem(root, sc, H) {
    const { el, css, S, rich, vis, eout, at, esc } = H;
    const head = el('div', 'eyebrow', esc(S('problem.head')), root); css(head, { position: 'absolute', left: 150, top: 120 });
    const rows = S('problem.rows').map(([q, sub, answer], i) => {
      const card = el('div', 'card', null, root);
      css(card, { left: 150, top: 220 + i * 200, width: 1620, height: 170, padding: '26px 40px', display: 'grid', gridTemplateColumns: '900px 1fr', alignItems: 'center', columnGap: '40px' });
      const l = el('div', null, null, card);
      const a = el('div', null, esc(q), l); css(a, { fontFamily: 'var(--sans)', fontWeight: 700, fontSize: 46, color: 'var(--ink)' });
      const b = el('div', null, esc(sub), l); css(b, { fontFamily: 'var(--mono)', fontSize: 26, color: 'var(--muted)', marginTop: 10 });
      const r = el('div', null, null, card); css(r, { textAlign: 'right' });
      const chip = el('span', 'chip az', rich(answer), r); css(chip, { fontSize: 27 });
      return { card, chip, t: at(sc, 'c' + (i + 1)) - 0.2 };
    });
    const ans = el('div', 'lead', rich(S('problem.answer')), root);
    css(ans, { position: 'absolute', left: 150, top: 860, width: 1620, fontFamily: 'var(--mono)', fontSize: 44, color: 'var(--ink)' });
    const tAns = at(sc, 'c4');
    return (t) => {
      head.style.opacity = vis(t, 0.1);
      for (const r of rows) {
        const v = vis(t, r.t, 1e9, 0.5); r.card.style.opacity = v; r.card.style.transform = `translateY(${(1 - eout(v)) * 24}px)`;
        const c = vis(t, tAns - 0.1, 1e9, 0.5); r.chip.style.opacity = c; r.chip.style.transform = `translateX(${(1 - eout(c)) * 30}px)`;
      }
      const v = vis(t, tAns + 0.3, 1e9, 0.6); ans.style.opacity = v; ans.style.transform = `translateY(${(1 - eout(v)) * 20}px)`;
    };
  },

  /** Three real catalogue files on the left (they appear with cue 1), a real terminal on the right. */
  gitops(root, sc, H) {
    const { el, css, vis, eout, at, esc, windowEl, terminal, hl, D } = H;
    const files = D.codes[sc.id];
    if (!files) throw new Error('gitops: no files');
    const LH = 32, X = 70, W = 900;
    let y = 40;
    const wins = files.map((c, i) => {
      const h = 52 + c.lines.length * LH + 30;
      const name = c.file.split('/').pop(), dir = c.file.split('/').slice(-2, -1)[0];
      const w = windowEl(root, { x: X, y, w: W, h, title: `<b>${esc(name)}</b>  ·  ${esc(dir)}/` });
      const code = el('div', 'code', null, w.body); css(code, { fontSize: 20, padding: '14px 0' });
      c.lines.forEach((l, j) => { const e = el('span', 'l', `<span class="n">${c.first + j}</span>${hl(c.file, l)}`, code); css(e, { height: LH, lineHeight: LH + 'px' }); });
      y += h + 18;
      return { win: w.win, t: i === 0 ? 0.3 : at(sc, 'c1') + (i - 1) * 0.9 };
    });
    const g = sc.spec.term;
    const tw = windowEl(root, { x: 1010, y: 40, w: 850, h: 880, title: 'terminal' });
    const box = tw.body; const draw = terminal(box, sc, g.items, g.opts);
    css(box.querySelector('.term'), { fontSize: 21, lineHeight: '33px' });
    const tTerm = Math.max(0, at(sc, g.items[0].at) - 0.6);
    return (t) => {
      for (const w of wins) { const v = vis(t, w.t, 1e9, 0.5); w.win.style.opacity = v; w.win.style.transform = `translateY(${(1 - eout(v)) * 20}px)`; }
      const v = vis(t, tTerm, 1e9, 0.5); tw.win.style.opacity = v; tw.win.style.transform = `translateY(${(1 - eout(v)) * 20}px)`;
      draw(t);
    };
  },

  /** The pieces (guides/architecture.md): boxes appear with the cue that names them. */
  arch(root, sc, H) {
    const { el, css, S, rich, vis, eout, at, esc } = H;
    const head = el('div', 'eyebrow', esc(S('arch.head')), root); css(head, { position: 'absolute', left: 90, top: 40 });
    const NS = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(NS, 'svg'); svg.setAttribute('width', 1920); svg.setAttribute('height', 1080);
    Object.assign(svg.style, { position: 'absolute', left: 0, top: 0 }); root.appendChild(svg);
    const box = (key, x, y, w, h, tone, cue) => {
      const b = el('div', 'card', null, root);
      css(b, { left: x, top: y, width: w, height: h, padding: '18px 26px', display: 'flex', flexDirection: 'column', justifyContent: 'center' });
      if (tone) b.style.borderColor = tone;
      const a = el('div', null, esc(S(key)), b); css(a, { fontFamily: 'var(--mono)', fontWeight: 700, fontSize: 32, color: 'var(--ink)' });
      if (window.DATA.strings[key + '.sub'] != null) { const s = el('div', null, rich(S(key + '.sub')), b); css(s, { fontFamily: 'var(--mono)', fontSize: 22, color: 'var(--muted)', marginTop: 8 }); }
      return { e: b, t: at(sc, cue), x, y, w, h };
    };
    const AZ = 'rgba(76,178,255,.6)', AM = 'rgba(246,178,60,.6)', GR = 'rgba(57,217,138,.55)', VI = 'rgba(169,139,255,.6)';
    const B = {
      browser: box('arch.browser', 90, 470, 250, 110, null, 0.3),
      proxy: box('arch.proxy', 420, 470, 200, 110, null, 0.5),
      cp: box('arch.cp', 720, 270, 420, 130, AM, 'c0+0.6'),
      agent: box('arch.agent', 720, 650, 420, 130, AZ, 'c0+3.0'),
      models: box('arch.models', 1290, 880, 520, 120, null, 'c0+4.0'),
      mcp: box('arch.mcp', 1290, 500, 520, 110, GR, 'c1+0.8'),
      apimcp: box('arch.apimcp', 1290, 660, 520, 130, GR, 'c1+2.4'),
      db: box('arch.db', 720, 110, 420, 100, null, 'c2+2.6'),
      idp: box('arch.idp', 90, 250, 530, 130, null, 'c2+0.4'),
      ec: box('arch.ec', 90, 800, 530, 130, VI, 'c3+0.4'),
    };
    const mid = (b, side) => ({ l: [b.x, b.y + b.h / 2], r: [b.x + b.w, b.y + b.h / 2], t: [b.x + b.w / 2, b.y], b: [b.x + b.w / 2, b.y + b.h] }[side]);
    const line = (a, sa, b, sb, cue) => {
      const p = document.createElementNS(NS, 'path'); const [x1, y1] = mid(B[a], sa), [x2, y2] = mid(B[b], sb);
      const mx = (x1 + x2) / 2;
      p.setAttribute('d', sa === 'r' || sa === 'l' ? `M${x1},${y1} C${mx},${y1} ${mx},${y2} ${x2},${y2}` : `M${x1},${y1} C${x1},${(y1 + y2) / 2} ${x2},${(y1 + y2) / 2} ${x2},${y2}`);
      p.setAttribute('fill', 'none'); p.setAttribute('stroke', '#2b6f9e'); p.setAttribute('stroke-width', 3);
      svg.appendChild(p); const L = p.getTotalLength(); p.style.strokeDasharray = L;
      return { p, L, t: at(sc, cue) };
    };
    const lines = [
      line('browser', 'r', 'proxy', 'l', 0.6),
      line('proxy', 'r', 'cp', 'l', 'c0+1.0'),
      line('proxy', 'r', 'agent', 'l', 'c0+3.4'),
      line('agent', 't', 'cp', 'b', 'c0+3.8'),
      line('agent', 'r', 'models', 'l', 'c0+4.4'),
      line('agent', 'r', 'mcp', 'l', 'c1+1.2'),
      line('agent', 'r', 'apimcp', 'l', 'c1+2.8'),
      line('cp', 't', 'db', 'b', 'c2+3.0'),
      line('ec', 'r', 'agent', 'l', 'c3+0.8'),
    ];
    const token = el('div', 'pill amber', rich(S('arch.token')), root); css(token, { left: 90, top: 990 });
    const tTok = at(sc, 'c2');
    return (t) => {
      head.style.opacity = vis(t, 0.1);
      for (const k in B) { const b = B[k]; const v = vis(t, b.t, 1e9, 0.5); b.e.style.opacity = v; b.e.style.transform = `translateY(${(1 - eout(v)) * 16}px)`; }
      for (const l of lines) { const v = eout(Math.min(1, Math.max(0, (t - l.t) / 0.7))); l.p.style.strokeDashoffset = l.L * (1 - v); l.p.style.opacity = v > 0 ? 1 : 0; }
      const v = vis(t, tTok, 1e9, 0.5); token.style.opacity = v;
    };
  },
});
