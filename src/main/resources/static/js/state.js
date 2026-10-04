/**
 * state.js — the single source of truth on the client. Views subscribe and
 * re-render whenever something changes, so no view has to know about the others.
 *
 * `jobs` are board summaries (no job ad, no analysis body); the job panel
 * fetches the full detail of one job when it opens.
 */

export const state = {
  user: null,
  jobs: [],
  cvs: [],
  ai: false,
  funnel: { applied: 0, interviewed: 0 },
  activeTasks: [],
  filter: ''
};

const listeners = new Set();

export function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export function emit() {
  listeners.forEach((fn) => fn(state));
}

export function setBoard({ jobs, cvs, ai, funnel, activeTasks }) {
  state.jobs = jobs || [];
  state.cvs = cvs || [];
  state.ai = Boolean(ai);
  state.funnel = funnel || { applied: 0, interviewed: 0 };
  state.activeTasks = activeTasks || [];
  emit();
}

export function setUser(user) {
  state.user = user;
  emit();
}

export function getJob(id) {
  return state.jobs.find((j) => j.id === id) || null;
}

/** Takes a summary or a full detail; keeps only what the board needs. */
export function upsertJob(job) {
  const existing = getJob(job.id);
  const summary = {
    id: job.id,
    company: job.company,
    role: job.role,
    location: job.location,
    workMode: job.workMode,
    salary: job.salary,
    status: job.status,
    order: job.order,
    appliedOn: job.appliedOn,
    followUpOn: job.followUpOn,
    createdAt: job.createdAt,
    analysis: 'analysis' in job
      ? (job.analysis ? { score: job.analysis.score, band: job.analysis.band, cvLabel: job.analysis.cvLabel } : null)
      : existing?.analysis ?? null
  };
  if (existing) Object.assign(existing, summary);
  else state.jobs.push(summary);
  emit();
}

export function removeJob(id) {
  state.jobs = state.jobs.filter((j) => j.id !== id);
  emit();
}

export function upsertCv(cv) {
  if (cv.isDefault) state.cvs.forEach((c) => { c.isDefault = false; });
  const i = state.cvs.findIndex((c) => c.id === cv.id);
  if (i >= 0) state.cvs[i] = cv;
  else state.cvs.push(cv);
  emit();
}

export function removeCv(id) {
  const wasDefault = state.cvs.find((c) => c.id === id)?.isDefault;
  state.cvs = state.cvs.filter((c) => c.id !== id);
  if (wasDefault && state.cvs.length) state.cvs[0].isDefault = true;
  emit();
}

export function defaultCv() {
  return state.cvs.find((c) => c.isDefault) || state.cvs[0] || null;
}

/** AI tasks in progress, so the board can mark cards that are being worked on. */
export function setTaskActive(task, active) {
  state.activeTasks = state.activeTasks.filter((t) => t.id !== task.id);
  if (active) state.activeTasks.push(task);
  emit();
}

export function setFilter(text) {
  state.filter = text;
  emit();
}
