import OAuthProvider, { OAuthError } from '@cloudflare/workers-oauth-provider';
import { type ClaudeAccess, SCOPE, handleSignIn, isClaudeTokenRequest, isCurrent } from './signin';
import { type Env, log } from './state';
import { handlePhone } from './sync';
import { handleClaude } from './tools';

const TOKEN_PATH = '/oauth/token';

// The sign-in library writes addresses from requests to the log. The relay's own lines use console.log.
console.warn = () => {};

type ClaudeContext = ExecutionContext & { props?: ClaudeAccess };

/** Built per address, so the relay's own address never has to be written down in this public repo. */
function relayAt(origin: string) {
  return new OAuthProvider<Env>({
    apiRoute: '/mcp',
    apiHandler: {
      async fetch(request: Request, env: Env, ctx: ExecutionContext) {
        if (!(await isCurrent(env, (ctx as ClaudeContext).props))) return signInAgain(origin);
        return handleClaude(request, env);
      },
    },
    defaultHandler: {
      async fetch(request: Request, env: Env) {
        const { pathname } = new URL(request.url);
        if (pathname === '/authorize') return handleSignIn(request, env);
        if (pathname.startsWith('/sync/')) return handlePhone(request, env);
        return new Response('Not found', { status: 404 });
      },
    },
    authorizeEndpoint: '/authorize',
    tokenEndpoint: TOKEN_PATH,
    // Claude identifies itself with a document on claude.ai. There is no open registration.
    clientIdMetadataDocumentEnabled: true,
    scopesSupported: [SCOPE, 'offline_access'],
    requiredScopes: [SCOPE],
    resourceMetadata: { resource: `${origin}/mcp`, authorization_servers: [origin] },
    accessTokenTTL: 60 * 60,
    refreshTokenTTL: 30 * 24 * 60 * 60,
    refreshTokenIdleTTL: 30 * 24 * 60 * 60,
    async tokenExchangeCallback({ env, props }) {
      if (!(await isCurrent(env, props))) {
        throw new OAuthError('invalid_grant', { description: 'The Lab was disconnected. Connect again.' });
      }
    },
    onError() {}, // the default writes request details to the log
  });
}

function signInAgain(origin: string) {
  const challenge = `Bearer error="invalid_token", resource_metadata="${origin}/.well-known/oauth-protected-resource/mcp", scope="${SCOPE}"`;
  return Response.json({ error: 'invalid_token' }, { status: 401, headers: { 'WWW-Authenticate': challenge } });
}

const relays = new Map<string, OAuthProvider<Env>>();

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    try {
      const { origin, pathname } = new URL(request.url);
      if (pathname === TOKEN_PATH && request.method === 'POST' && !(await isClaudeTokenRequest(request))) {
        return Response.json({ error: 'invalid_client' }, { status: 400, headers: { 'Cache-Control': 'no-store' } });
      }
      let relay = relays.get(origin);
      if (!relay) {
        if (relays.size > 10) relays.clear();
        relays.set(origin, (relay = relayAt(origin)));
      }
      return await relay.fetch(request, env, ctx);
    } catch {
      log('request', false);
      return Response.json({ error: 'relay_failed' }, { status: 500 });
    }
  },
} satisfies ExportedHandler<Env>;
