(() => {
  const waits = new Map();
  let n = 0;
  const down = m => {
    const w = m && waits.get(m.id);
    if (!w) return;
    waits.delete(m.id);
    if (typeof m.failed === 'string') w[1](new Error(m.failed)); else w[0](String(m.text === undefined ? '' : m.text));
  };
  addEventListener('message', e => { if (parent !== window && e.source === parent) down(e.data); });
  Object.defineProperty(window, 'house', {value: Object.freeze({
    say: text => new Promise((yes, no) => {
      if (parent === window) { no(new Error('there is nobody to tell')); return; }
      const id = ++n;
      waits.set(id, [yes, no]);
      parent.postMessage({say: String(text), id}, '*');
    })
  })});
})();
