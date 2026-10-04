/**
 * board.js — the Kanban board.
 *
 * Drag and drop uses the browser's native HTML5 API: no library. On drop the
 * client sends only the target column and the index within it; the server
 * works out the card's position, so two tabs can't scramble the order. The
 * card moves on screen at once and moves back if saving fails.
 */
import { $, esc, toast, todayISO, daysBetween, daysAgoText } from './util.js';
import { api } from './api.js';
import { state, getJob, upsertJob, subscribe } from './state.js';

export const COLUMNS = [
  { id: 'saved', label: 'Saved', empty: 'Jobs you\'re considering. Add one with "Add job".' },
  { id: 'applied', label: 'Applied', empty: 'Drag a card here once you\'ve sent the application.' },
  { id: 'interview', label: 'Interviewing', empty: 'Move a card here when an interview is scheduled.' },
  { id: 'offer', label: 'Offer', empty: 'Offers land here.' },
  { id: 'rejected', label: 'Rejected', empty: 'Closed applications stay here for reference.' }
];

const ACTIVE = ['applied', 'interview'];
let openJobHandler = () => {};
let draggingId = null;

export function initBoard({ onOpenJob }) {
  openJobHandler = onOpenJob;
  subscribe(renderBoard);
}

function matchesFilter(job) {
  const q = state.filter.trim().toLowerCase();
  if (!q) return true;
  return [job.company, job.role, job.location, job.salary]
    .some((v) => String(v || '').toLowerCase().includes(q));
}

const byOrder = (a, b) => (a.order ?? 0) - (b.order ?? 0);

function renderBoard() {
  const board = $('#board');
  if (!board) return;
  board.innerHTML = '';

  for (const col of COLUMNS) {
    const jobs = state.jobs.filter((j) => j.status === col.id && matchesFilter(j)).sort(byOrder);

    const column = document.createElement('section');
    column.className = `column col-${col.id}`;
    column.dataset.status = col.id;
    column.setAttribute('aria-label', `${col.label}, ${jobs.length} jobs`);
    column.innerHTML = `
      <header class="column-head">
        <h2>${col.label}</h2>
        <span class="count">${jobs.length}</span>
      </header>
      <div class="column-list"></div>
    `;

    const list = column.querySelector('.column-list');
    if (!jobs.length) {
      list.innerHTML = `<p class="column-empty">${state.filter ? 'No matches.' : esc(col.empty)}</p>`;
    }
    jobs.forEach((job) => list.appendChild(card(job)));

    wireDropTarget(column, list);
    board.appendChild(column);
  }
}

function followUpBadge(job) {
  if (!ACTIVE.includes(job.status) || !job.followUpOn) return '';
  const d = daysBetween(todayISO(), job.followUpOn);
  if (d < 0) return '<span class="badge badge-due">Follow-up overdue</span>';
  if (d === 0) return '<span class="badge badge-due">Follow up today</span>';
  if (d <= 3) return `<span class="badge badge-soon">Follow up in ${d} day${d > 1 ? 's' : ''}</span>`;
  return '';
}

function workingBadge(job) {
  const task = state.activeTasks.find((t) => t.jobId === job.id);
  if (!task) return '';
  const what = task.type === 'cover_letter' ? 'Writing letter' : 'Analyzing';
  return `<span class="badge badge-working">${what}…</span>`;
}

function card(job) {
  const el = document.createElement('article');
  el.className = 'card';
  el.draggable = true;
  el.tabIndex = 0;
  el.dataset.id = job.id;

  const place = [job.location, job.workMode && { remote: 'Remote', hybrid: 'Hybrid', onsite: 'On-site' }[job.workMode]]
    .filter(Boolean).join(', ');

  const score = job.analysis
    ? `<span class="badge score score-${esc(job.analysis.band)}" title="Match with ${esc(job.analysis.cvLabel || 'your CV')}">${job.analysis.score}% match</span>`
    : '';

  const applied = job.appliedOn && job.status !== 'saved'
    ? `<span class="card-when">Applied ${daysAgoText(job.appliedOn)}</span>`
    : '';

  el.innerHTML = `
    <p class="card-company">${esc(job.company || 'Unknown company')}</p>
    <h3 class="card-role">${esc(job.role || 'Untitled role')}</h3>
    ${place ? `<p class="card-place">${esc(place)}</p>` : ''}
    <div class="card-foot">${score}${workingBadge(job)}${followUpBadge(job)}${applied}</div>
  `;

  el.addEventListener('click', () => openJobHandler(job.id));
  el.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openJobHandler(job.id); }
  });

  el.addEventListener('dragstart', (e) => {
    draggingId = job.id;
    e.dataTransfer.effectAllowed = 'move';
    e.dataTransfer.setData('text/plain', job.id);
    requestAnimationFrame(() => el.classList.add('is-dragging'));
  });
  el.addEventListener('dragend', () => {
    draggingId = null;
    el.classList.remove('is-dragging');
    document.querySelectorAll('.drop-marker').forEach((m) => m.remove());
    document.querySelectorAll('.column.is-over').forEach((c) => c.classList.remove('is-over'));
  });

  return el;
}

/** The card the dragged one should be inserted before, given the pointer's Y position. */
function cardAfterPointer(list, y) {
  const cards = [...list.querySelectorAll('.card:not(.is-dragging)')];
  return cards.find((c) => {
    const box = c.getBoundingClientRect();
    return y < box.top + box.height / 2;
  }) || null;
}

function wireDropTarget(column, list) {
  column.addEventListener('dragover', (e) => {
    if (!draggingId) return;
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
    column.classList.add('is-over');

    let marker = list.querySelector('.drop-marker');
    if (!marker) {
      document.querySelectorAll('.drop-marker').forEach((m) => m.remove());
      marker = document.createElement('div');
      marker.className = 'drop-marker';
    }
    const before = cardAfterPointer(list, e.clientY);
    if (before) list.insertBefore(marker, before);
    else list.appendChild(marker);
  });

  column.addEventListener('dragleave', (e) => {
    if (!column.contains(e.relatedTarget)) {
      column.classList.remove('is-over');
      list.querySelector('.drop-marker')?.remove();
    }
  });

  column.addEventListener('drop', (e) => {
    e.preventDefault();
    const id = e.dataTransfer.getData('text/plain') || draggingId;
    const marker = list.querySelector('.drop-marker');
    column.classList.remove('is-over');
    if (!id || !marker) return;

    const neighbour = (dir) => {
      let n = marker[dir];
      while (n && !(n.classList?.contains('card') && n.dataset.id !== id)) n = n[dir];
      return n ? n.dataset.id : null;
    };
    const nextId = neighbour('nextElementSibling');
    const prevId = neighbour('previousElementSibling');
    marker.remove();

    // Index within the whole column (a search filter may be hiding some cards).
    const status = column.dataset.status;
    const columnIds = state.jobs.filter((j) => j.status === status && j.id !== id).sort(byOrder).map((j) => j.id);
    let index;
    if (nextId) index = columnIds.indexOf(nextId);
    else if (prevId) index = columnIds.indexOf(prevId) + 1;
    else index = columnIds.length;

    moveJob(id, status, Math.max(0, index));
  });
}

/** Moves a card on screen at once, then saves; puts it back if saving fails. */
export async function moveJob(id, status, index) {
  const job = getJob(id);
  if (!job) return null;

  const before = { ...job };
  const column = state.jobs.filter((j) => j.status === status && j.id !== id).sort(byOrder);
  const prev = column[index - 1];
  const next = column[index];
  const optimisticOrder = prev && next ? (prev.order + next.order) / 2
    : prev ? prev.order + 1024 : next ? next.order - 1024 : 0;
  upsertJob({ ...job, status, order: optimisticOrder });

  try {
    const saved = await api.moveJob(id, status, index);
    upsertJob(saved);
    if (status !== before.status) {
      toast(`Moved to ${COLUMNS.find((c) => c.id === status)?.label}`);
    }
    return saved;
  } catch (err) {
    upsertJob(before);
    toast(err.message, 'error');
    return null;
  }
}
