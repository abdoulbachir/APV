// Emailed links (contract/email.md 3 and 14): the token is read from the fragment of a link page,
// removed from the address bar and the history entry, and kept in memory only. The email link
// operations go out once, as POSTs with the session's token and the token in the body.
import assert from 'node:assert/strict';
import { test, before, after, beforeEach } from 'node:test';
import { createServer } from 'vite';

let server, links, createIdentityClient;
before(async () => {
  server = await createServer({ configFile: 'vite.config.ts', server: { middlewareMode: true, hmr: false, watch: null }, logLevel: 'silent' });
  links = await server.ssrLoadModule('/src/identity/link-token.ts');
  ({ createIdentityClient } = await server.ssrLoadModule('/src/api/identity-client.ts'));
});
after(async () => { await server?.close(); });
beforeEach(() => links.forgetLinkToken());

function fakeHistory() {
  const replaced = [];
  return { replaced, state: { key: 'router-key', idx: 0 }, replaceState(state, _title, url) { replaced.push({ state, url }); } };
}
const token = 'Aq3_xY7-kLmN0pQrStUvWxYz0123456789abcdefABC';

for (const path of ['/auth/verify-email', '/auth/set-password', '/auth/confirm-email', '/email/opt-out']) {
  test(`a link to ${path} gives its token to that page only, and leaves no fragment behind`, () => {
    const history = fakeHistory();
    links.captureLinkToken({ pathname: path, search: '', hash: '#' + token }, history);
    assert.deepEqual(history.replaced, [{ state: { key: 'router-key', idx: 0 }, url: path }], 'the same history entry, without the fragment');
    assert.equal(links.linkTokenFor(path), token);
    const other = path === '/email/opt-out' ? '/auth/verify-email' : '/email/opt-out';
    assert.equal(links.linkTokenFor(other), null, 'a token of one page is never offered to another');
  });
}

test('other pages and empty fragments are left alone', () => {
  const history = fakeHistory();
  links.captureLinkToken({ pathname: '/', search: '', hash: '#how' }, history);
  links.captureLinkToken({ pathname: '/auth/verify-email', search: '', hash: '' }, history);
  links.captureLinkToken({ pathname: '/auth/verify-email', search: '', hash: '#' }, history);
  assert.deepEqual(history.replaced, []);
  assert.equal(links.linkTokenFor('/auth/verify-email'), null);
});

test('a query is kept and the token is forgotten once used', () => {
  const history = fakeHistory();
  links.captureLinkToken({ pathname: '/email/opt-out', search: '?lang=fr', hash: '#' + token }, history);
  assert.equal(history.replaced[0].url, '/email/opt-out?lang=fr');
  links.forgetLinkToken();
  assert.equal(links.linkTokenFor('/email/opt-out'), null);
});

test('the link operations are single POSTs to their paths, with the token in the body', async () => {
  const calls = [];
  const client = createIdentityClient(async (path, options) => {
    calls.push({ path, method: options.method, body: options.body, csrf: options.headers['X-CSRF-TOKEN'], referrer: options.referrerPolicy });
    return path.endsWith('/auth/verify-email')
      ? new Response(JSON.stringify({ account: {} }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      : path.endsWith('/resend') || path.endsWith('/password-reset')
        ? new Response(JSON.stringify({ status: 'accepted' }), { status: 202, headers: { 'Content-Type': 'application/json' } })
        : new Response(null, { status: 204 });
  });
  await client.post('confirmSignUp', { token, password: 'a long enough password' }, 'en', 'csrf-token-0001');
  await client.post('resendSignUpLink', { email: 'donor@example.invalid' }, 'fr', 'csrf-token-0001');
  await client.post('requestPasswordReset', { email: 'donor@example.invalid' }, 'en', 'csrf-token-0001');
  await client.post('confirmEmailChange', { token }, 'en', 'csrf-token-0001');
  await client.post('optOutOfGiftEmails', { token }, 'en', 'csrf-token-0001');
  assert.deepEqual(calls.map(c => c.path), ['/api/auth/verify-email', '/api/auth/verify-email/resend', '/api/auth/password-reset', '/api/auth/email-change/confirm', '/api/email/opt-out']);
  for (const call of calls) {
    assert.equal(call.method, 'POST');
    assert.equal(call.csrf, 'csrf-token-0001');
    assert.equal(call.referrer, 'no-referrer');
    assert.ok(!call.path.includes(token), 'the token never goes into an address');
  }
  assert.equal(JSON.parse(calls[3].body).token, token);
});

test('email_unavailable is a known refusal, not an unexpected answer', async () => {
  const client = createIdentityClient(async () => new Response(JSON.stringify({ error: { code: 'email_unavailable', message: 'x' } }), { status: 403, headers: { 'Content-Type': 'application/json' } }));
  await assert.rejects(client.post('requestPasswordReset', { email: 'donor@example.invalid' }, 'en', 'csrf-token-0001'), e => e.code === 'email_unavailable' && e.status === 403);
});
