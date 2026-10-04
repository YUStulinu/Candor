/**
 * tasks.js — waiting for AI work that runs in the server's queue.
 *
 * Starting an analysis returns at once with a queued task. waitForTask()
 * polls it — quickly at first, then less often — until it succeeds or fails.
 * Several parts of the page may wait on the same task (e.g. after reopening
 * the job panel); they share one poller.
 */
import { api } from './api.js';

const TERMINAL = new Set(['succeeded', 'failed', 'cancelled']);
const MAX_WAIT_MS = 10 * 60 * 1000;
const pollers = new Map();

export const TASK_LABEL = {
  queued: 'Waiting in the queue…',
  running: 'Working on it…'
};

/**
 * Resolves with the finished task, or rejects with the task's own error message.
 * `onUpdate(task)` is called on every status change (queued → running, retries).
 */
export function waitForTask(task, onUpdate = () => {}) {
  onUpdate(task);
  if (TERMINAL.has(task.status)) return settle(task);

  let poller = pollers.get(task.id);
  if (!poller) {
    poller = { listeners: new Set(), promise: null };
    poller.promise = poll(task, poller).finally(() => pollers.delete(task.id));
    pollers.set(task.id, poller);
  }
  poller.listeners.add(onUpdate);
  return poller.promise.then(settle);
}

async function poll(initial, poller) {
  const started = Date.now();
  let task = initial;
  let delay = 800;
  while (!TERMINAL.has(task.status)) {
    if (Date.now() - started > MAX_WAIT_MS) {
      throw new Error('This is taking unusually long. Reload the page later to see the result.');
    }
    await new Promise((r) => setTimeout(r, delay));
    delay = Math.min(delay * 1.4, 3000);
    const next = await api.task(task.id);
    if (next.status !== task.status || next.attempts !== task.attempts) {
      poller.listeners.forEach((fn) => fn(next));
    }
    task = next;
  }
  return task;
}

function settle(task) {
  if (task.status === 'succeeded') return task;
  if (task.status === 'cancelled') throw new Error('The request was cancelled.');
  throw new Error(task.error?.message || 'The AI request failed. Please try again.');
}

/** A short description of where a task stands, including retries after a temporary error. */
export function describeTask(task) {
  if (task.status === 'queued' && task.attempts > 0) {
    return `${task.error?.message || 'A temporary problem occurred.'} Retry ${task.attempts + 1} of ${task.maxAttempts} coming up…`;
  }
  return TASK_LABEL[task.status] || '';
}
