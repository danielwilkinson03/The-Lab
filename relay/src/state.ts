import type { OAuthHelpers } from '@cloudflare/workers-oauth-provider';
import type { Section } from './format';

export interface Env {
  DB: D1Database;
  OAUTH_KV: KVNamespace;
  OAUTH_PROVIDER: OAuthHelpers;
  /** Made by the owner's Cloudflare account at setup. Changing it cuts off the old phone. */
  SETUP_CODE?: string;
}

export type State = {
  pairing_id: string | null;
  key_hash: string | null;
  used_code_hash: string | null;
  disconnected_key_hash: string | null;
  nutrition_on: number;
  weight_on: number;
  goals_on: number;
  habits_on: number;
  workouts_on: number;
  utc_offset_minutes: number;
  synced_rev: number | null;
  complete: number;
  data_as_of: string | null;
  last_sync_id: string | null;
  sync_id: string | null;
  sync_from_rev: number | null;
  sync_to_rev: number | null;
  sync_started_at: string | null;
  sync_utc_offset_minutes: number | null;
  parts_received: number;
  sync_last_rev: number | null;
  sync_last_kind: string | null;
  sync_last_id: string | null;
};

export const readState = (db: D1Database) => db.prepare('SELECT * FROM state WHERE id = 1');
export const getState = async (db: D1Database) => (await readState(db).first<State>())!;
export const isOn = (state: State, section: Section) => state[`${section}_on`] === 1;

export async function sha256(value: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  return [...new Uint8Array(digest)].map((byte) => byte.toString(16).padStart(2, '0')).join('');
}

/** Changing or removing the setup code in the Cloudflare account cuts off the old phone and Claude at once, before a new one is used. */
export const wasReplaced = async (state: State, env: Env) =>
  !env.SETUP_CODE || (await sha256(env.SETUP_CODE)) !== state.used_code_hash;

/** The only thing the relay ever logs: when, what, and whether it worked. */
export function log(what: string, ok: boolean) {
  console.log(JSON.stringify({ time: new Date().toISOString(), what, ok }));
}
