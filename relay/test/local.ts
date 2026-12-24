// The real relay, plus addresses that let the app's tests start over. Only for `npm run test-relay` on this
// computer, with made-up data: it is never deployed.
import relay from '../src/index';
import type { Env } from '../src/state';
import { handleClaude } from '../src/tools';

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const { pathname } = new URL(request.url);
    if (pathname === '/test/setup-code') {
      await env.OAUTH_KV.put('test-setup-code', await request.text());
      return Response.json({});
    }
    if (pathname === '/test/records') {
      const { results } = await env.DB.prepare('SELECT kind, id, rev, data FROM records ORDER BY rev, kind, id').all<{ data: string }>();
      return Response.json({ records: results.map((row) => ({ ...row, data: JSON.parse(row.data) })) });
    }
    // Claude's tools without the sign-in, which looks up claude.ai and has its own tests.
    if (pathname === '/test/claude') return handleClaude(new Request(new URL('/mcp', request.url), request), env);
    const SETUP_CODE = (await env.OAUTH_KV.get('test-setup-code')) ?? undefined;
    return relay.fetch(request, { ...env, SETUP_CODE }, ctx);
  },
} satisfies ExportedHandler<Env>;
