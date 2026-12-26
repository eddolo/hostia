(() => {
  if (!window.HTMLDialogElement) return;
  const links = [...document.querySelectorAll('a.zoom')];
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
  links.forEach((link, index) => link.onclick = event => {
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    show(index);
  });
  previous.onclick = () => show(current - 1);
  next.onclick = () => show(current + 1);
  close.onclick = () => viewer.close();
  viewer.onclick = event => { if (event.target === viewer) viewer.close(); };
  viewer.onkeydown = event => {
    if (event.key === 'ArrowRight') next.click();
    if (event.key === 'ArrowLeft') previous.click();
  };
})();
