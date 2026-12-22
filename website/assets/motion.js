// The example is a local animation. It never requests a file.
const motion = matchMedia('(prefers-reduced-motion: no-preference)')
const demo = document.querySelector('.demo')
const control = demo.querySelector('button')
const value = demo.querySelector('.demo-value')
const icon = control.querySelector('path')
let progress = 32
let playing = motion.matches
let visible = false
let frame
let previous

function renderDemo() {
  demo.style.setProperty('--progress', progress / 100)
  value.textContent = Math.floor(progress) + '%'
}

function advance(now) {
  progress = Math.min(100, progress + (now - (previous ?? now)) / 120)
  previous = now
  renderDemo()
  if (progress === 100) {
    playing = false
    syncDemo()
  } else {
    frame = requestAnimationFrame(advance)
  }
}

function syncDemo() {
  cancelAnimationFrame(frame)
  previous = undefined
  const action = playing ? 'Pause' : progress === 100 ? 'Replay' : 'Play'
  control.setAttribute('aria-label', action + ' download demo')
  icon.setAttribute('d', playing ? 'M5 4h5v16H5zM14 4h5v16h-5z' : 'M7 4v16l13-8z')
  if (playing && visible && !document.hidden) frame = requestAnimationFrame(advance)
}

control.addEventListener('click', () => {
  if (progress === 100) progress = 0
  playing = !playing
  syncDemo()
})
control.hidden = false
document.addEventListener('visibilitychange', syncDemo)
motion.addEventListener('change', () => {
  playing = false
  syncDemo()
})
if ('IntersectionObserver' in window) {
  const observer = new IntersectionObserver(entries => {
    for (const entry of entries) {
      if (entry.target === demo) {
        visible = entry.isIntersecting
        syncDemo()
      } else if (entry.isIntersecting) {
        entry.target.classList.add('enter-view')
        observer.unobserve(entry.target)
      }
    }
  }, {threshold: 0.1})
  observer.observe(demo)
  document.querySelectorAll('.sectionhead, .webfeature, .features, .get').forEach(el => observer.observe(el))
} else {
  visible = true
}
syncDemo()
