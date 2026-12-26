(() => {
  const tour = document.querySelector('.showcase');
  if (!tour) return;
  const slides = [...tour.querySelectorAll('figure')];
  const controls = document.createElement('div');
  controls.innerHTML = '<div class="apps" role="group" aria-label="Choose app"></div><div class="views" role="group" aria-label="Choose screen"></div>';
  const [apps, views] = controls.children;
  const arrows = document.createElement('div');
  arrows.className = 'arrows';
  const button = (parent, label, action) => {
    const el = document.createElement('button');
    el.textContent = label;
    el.onclick = action;
    parent.append(el);
    return el;
  };
  for (const app of new Set(slides.map(s => s.dataset.app))) {
    button(apps, app, () => select(slides.findIndex(s => s.dataset.app === app)));
  }
  slides.forEach((slide, i) => button(views, slide.dataset.view, () => select(i)));
  let current = 0;
  button(arrows, '←', () => select(current - 1)).ariaLabel = 'Previous view';
  button(arrows, '→', () => select(current + 1)).ariaLabel = 'Next view';
  tour.prepend(controls);
  tour.append(arrows);
  tour.classList.add('ready');
  const status = document.createElement('span');
  status.className = 'announcement';
  status.setAttribute('aria-live','polite');
  tour.append(status);
  function select(index) {
    current = (index + slides.length) % slides.length;
    const active = slides[current];
    const app = active.dataset.app;
    for (const b of apps.children) b.setAttribute('aria-pressed', b.textContent === app);
    slides.forEach((s,i) => {
      s.hidden = i !== current;
      views.children[i].hidden = s.dataset.app !== app;
      views.children[i].setAttribute('aria-pressed',i === current);
    });
    status.textContent = active.querySelector('a').dataset.caption;
  }
  select(0);
  tour.addEventListener('keydown', e => {
    if (!['ArrowLeft','ArrowRight'].includes(e.key)) return;
    e.preventDefault();
    select(current + (e.key === 'ArrowLeft' ? -1 : 1));
    if (views.contains(e.target)) views.children[current].focus();
    else if (apps.contains(e.target)) apps.querySelector('[aria-pressed=true]').focus();
    else if (e.target.matches('a')) slides[current].querySelector('a').focus();
  });
  let start;
  tour.addEventListener('touchstart', e => { start = e.touches.length === 1 ? e.touches[0] : null; }, {passive:true});
  tour.addEventListener('touchend', e => {
    if (!start) return;
    const dx = start.clientX-e.changedTouches[0].clientX;
    if (Math.abs(dx)>55 && Math.abs(dx)>2*Math.abs(start.clientY-e.changedTouches[0].clientY)) select(current + Math.sign(dx));
  });
})();
(() => {
  if (!window.HTMLDialogElement) return;
  const slides = [...document.querySelectorAll('.showcase a.zoom')];
  let links = [];
  const viewer = document.createElement('dialog');
  viewer.className = 'viewer';
  viewer.setAttribute('aria-labelledby', 'view-title');
  viewer.innerHTML = '<div><strong id="view-title" aria-live="polite"></strong><button aria-label="Previous screenshot">←</button><button aria-label="Next screenshot">→</button><button aria-label="Close" autofocus>×</button></div><a target="_blank" rel="noopener" title="Open original image in a new tab"><img></a>';
  document.body.append(viewer);
  const [previous, next, close] = viewer.querySelectorAll('button');
  const picture = viewer.querySelector('img');
  let current;
  function show(index) {
    current = (index + links.length) % links.length;
    const link = links[current];
    viewer.querySelector('strong').textContent = link.dataset.caption;
    picture.alt = link.querySelector('img').alt;
    picture.src = picture.parentElement.href = link.href;
    if (!viewer.open) viewer.showModal();
  }
  function bind(group) {
    group.forEach((link, index) => link.onclick = event => {
      if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
      event.preventDefault();
      links = group;
      previous.hidden = next.hidden = links.length < 2;
      viewer.classList.toggle('gallery-viewer', links.length > 1);
      show(index);
    });
  }
  bind(slides);
  for (const hero of document.querySelectorAll('.television a.zoom')) bind([hero]);
  previous.onclick = () => show(current - 1);
  next.onclick = () => show(current + 1);
  close.onclick = () => viewer.close();
  viewer.onclick = event => { if (event.target === viewer) viewer.close(); };
  viewer.onkeydown = event => {
    if (links.length < 2 || !['ArrowLeft','ArrowRight'].includes(event.key)) return;
    event.preventDefault();
    if (event.key === 'ArrowRight') next.click();
    if (event.key === 'ArrowLeft') previous.click();
  };
})();
