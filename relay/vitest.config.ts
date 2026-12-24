import path from 'node:path';
import { cloudflareTest, readD1Migrations } from '@cloudflare/vitest-plugin';
import { defineConfig } from 'vitest/config';

// Stands in for the document Claude publishes about itself, so tests never touch the internet.
const CLAUDE = 'https://claude.ai/oauth/test-client';
const outside = (request: { url: string }) =>
  request.url === CLAUDE
    ? new Response(
        JSON.stringify({
          client_id: CLAUDE,
          client_name: 'Claude <b>test</b>',
          redirect_uris: ['https://claude.ai/api/mcp/auth_callback', 'http://localhost/callback'],
          token_endpoint_auth_method: 'none',
        }),
        { headers: { 'Content-Type': 'application/json' } },
      )
    : new Response('blocked in tests', { status: 599 });

export default defineConfig(async () => ({
  plugins: [
    cloudflareTest({
      wrangler: { configPath: './wrangler.jsonc' },
      miniflare: {
        bindings: {
          TEST_MIGRATIONS: await readD1Migrations(path.join(import.meta.dirname, 'migrations')),
          SETUP_CODE: 'made-up-setup-code-0000000001',
        },
        outboundService: outside as any,
      },
    }),
  ],
}));
