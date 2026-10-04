/**
 * auth.js — the sign-in screen and the account dialog.
 */
import { $, $$, toast, withBusy } from './util.js';
import { api } from './api.js';
import { state, setUser } from './state.js';

let signedIn = () => {};
let signedOut = () => {};

export function initAuth({ onSignedIn, onSignedOut }) {
  signedIn = onSignedIn;
  signedOut = onSignedOut;

  $$('[data-auth-tab]').forEach((tab) => tab.addEventListener('click', () => showAuthTab(tab.dataset.authTab)));

  $('#loginForm').addEventListener('submit', (e) => submitAuth(e, (f) => api.login(f.email, f.password)));
  $('#registerForm').addEventListener('submit', (e) => submitAuth(e, (f) => api.register(f)));

  initAccountDialog();
}

function showAuthTab(name) {
  $$('[data-auth-tab]').forEach((t) => t.classList.toggle('is-active', t.dataset.authTab === name));
  $('#loginForm').hidden = name !== 'login';
  $('#registerForm').hidden = name !== 'register';
  $(`#${name}Form input`).focus();
}

async function submitAuth(e, call) {
  e.preventDefault();
  const form = e.currentTarget;
  const error = form.querySelector('[data-error]');
  error.hidden = true;
  const fields = Object.fromEntries(new FormData(form).entries());
  await withBusy(form.querySelector('button[type="submit"]'), 'One moment…', async () => {
    try {
      const user = await call(fields);
      form.reset();
      signedIn(user);
    } catch (err) {
      error.textContent = err.message;
      error.hidden = false;
    }
  });
}

export function showSignIn() {
  $('#appShell').hidden = true;
  $('#authScreen').hidden = false;
  $$('dialog[open]').forEach((d) => d.close());
  showAuthTab('login');
}

export function showApp() {
  $('#authScreen').hidden = true;
  $('#appShell').hidden = false;
  $('#accountBtn').textContent = state.user?.displayName || 'Account';
}

/* ---------------- Account dialog ---------------- */

function initAccountDialog() {
  const dialog = $('#accountDialog');
  $$('[data-close]', dialog).forEach((b) => b.addEventListener('click', () => dialog.close()));

  $('#accountBtn').addEventListener('click', async () => {
    $('#accountEmail').textContent = `Signed in as ${state.user.email}`;
    $('#renameForm').displayName.value = state.user.displayName;
    $('#usageLine').textContent = '';
    dialog.showModal();
    try {
      const u = await api.usage();
      $('#usageLine').textContent = `AI requests in the last 24 hours: ${u.requestsLast24h} of ${u.dailyLimit}.`;
    } catch { /* not essential */ }
  });

  $('#renameForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    try {
      const user = await api.rename(e.currentTarget.displayName.value.trim());
      setUser(user);
      $('#accountBtn').textContent = user.displayName;
      toast('Name saved');
    } catch (err) {
      toast(err.message, 'error');
    }
  });

  $('#passwordForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    const form = e.currentTarget;
    await withBusy(form.querySelector('button[type="submit"]'), 'Saving…', async () => {
      try {
        await api.changePassword(form.currentPassword.value, form.newPassword.value);
        form.reset();
        toast('Password changed. Other devices have been signed out.');
      } catch (err) {
        toast(err.message, 'error');
      }
    });
  });

  $('#logoutBtn').addEventListener('click', async () => {
    try { await api.logout(); } catch { /* the session is gone either way */ }
    dialog.close();
    signedOut();
  });

  $('#deleteAccountForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    const form = e.currentTarget;
    if (!confirm('Delete your account and everything in it? This cannot be undone.')) return;
    try {
      await api.deleteAccount(form.password.value);
      form.reset();
      dialog.close();
      toast('Your account was deleted.');
      signedOut();
    } catch (err) {
      toast(err.message, 'error');
    }
  });
}
