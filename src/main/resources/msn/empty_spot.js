
(() => {
  const W = innerWidth, H = innerHeight;
  const BAD_TAGS = ['a','button','iframe','input','select','textarea','video','label','summary','img'];
  const isBad = (el) => {
    for (let n = el; n; n = n.parentNode || n.host) {
      if (n.nodeType !== 1) continue;
      const t = n.tagName.toLowerCase();
      if (BAD_TAGS.includes(t)) return true;
      if (/(^|-)ads?(-|$)|native-ad|card|video|player|link/.test(t)) return true;
      const role = n.getAttribute('role');
      if (role === 'button' || role === 'link' || n.hasAttribute('href') || n.onclick) return true;
      if (getComputedStyle(n).cursor === 'pointer') return true;
    }
    return false;
  };
  const deepAt = (x, y) => {
    let el = document.elementFromPoint(x, y);
    while (el && el.shadowRoot) {
      const inner = el.shadowRoot.elementFromPoint(x, y);
      if (!inner || inner === el) break;
      el = inner;
    }
    return el;
  };
  for (const fx of [0.015, 0.985, 0.04, 0.96, 0.08, 0.92]) {
    for (const fy of [0.45, 0.6, 0.75, 0.9, 0.35]) {
      const x = Math.round(W * fx), y = Math.round(H * fy);
      const el = deepAt(x, y);
      if (el && !isBad(el)) return [x, y];
    }
  }
  return null;
})()
