// One-shot migration script: copies Admin Stats, Sessions, Events, Errors,
// User Insights, Supporters, and Active Announcements from Vercel / Firebase RTDB -> Supabase.
// Run AFTER executing supabase/schema.sql in Supabase SQL Editor:
//   node supabase/migrate-from-firebase.mjs

const SUPABASE_URL = String(process.env.SUPABASE_URL || 'https://vxdhcweqpssaawohmsbd.supabase.co').replace(/\/+$/, '');
const SUPABASE_SECRET_KEY = String(
  process.env.SUPABASE_SERVICE_ROLE_KEY ||
  process.env.SUPABASE_SECRET_KEY ||
  ''
).trim();
if (!SUPABASE_SECRET_KEY) {
  throw new Error('Missing SUPABASE_SECRET_KEY / SUPABASE_SERVICE_ROLE_KEY environment variable.');
}
const RTDB_BASE = 'https://movieauth-46600-default-rtdb.firebaseio.com';
const VERCEL_BASE = 'https://ayushflix-admin-panel.vercel.app';
const ADMIN_AUTH = { Authorization: 'Bearer ayushflix-admin-authorized' };

async function sb(path, method = 'POST', body = undefined, prefer = 'resolution=merge-duplicates') {
  const res = await fetch(`${SUPABASE_URL}${path}`, {
    method,
    headers: {
      apikey: SUPABASE_SECRET_KEY,
      'Content-Type': 'application/json',
      ...(prefer ? { Prefer: prefer } : {})
    },
    ...(body !== undefined ? { body: JSON.stringify(body) } : {})
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`Supabase ${method} ${path} -> ${res.status}: ${text}`);
  return text ? JSON.parse(text) : null;
}

async function fetchJson(url, headers = {}) {
  try {
    const res = await fetch(url, { headers });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  }
}

async function main() {
  console.log('1. Fetching live Admin Panel & RTDB data...');
  const [rtdbLifetime, rtdbSupporters, rtdbAnnouncements, vercelStats, vercelSessions, vercelEvents, vercelErrors, vercelInsights] =
    await Promise.all([
      fetchJson(`${RTDB_BASE}/lifetime_stats.json`),
      fetchJson(`${RTDB_BASE}/ayushflix_v3/supporters_index.json`),
      fetchJson(`${RTDB_BASE}/ayushflix_v3/admin_announcements.json`),
      fetchJson(`${VERCEL_BASE}/api/admin/stats?appId=all`, ADMIN_AUTH),
      fetchJson(`${VERCEL_BASE}/api/admin/sessions?appId=all&limit=all`, ADMIN_AUTH),
      fetchJson(`${VERCEL_BASE}/api/admin/events?appId=all`, ADMIN_AUTH),
      fetchJson(`${VERCEL_BASE}/api/admin/errors?appId=all`, ADMIN_AUTH),
      fetchJson(`${VERCEL_BASE}/api/admin/user-insights`, ADMIN_AUTH)
    ]);

  const lifetime = vercelStats?.stats?.lifetimeStats || rtdbLifetime || {
    totalStreams: 1000,
    byApp: { ayushflix: 1000, ayushmuzic: 0 }
  };

  console.log('2. Writing lifetime_stats, user_insights, and announcements to admin_kv...');
  const kvRows = [
    { key: 'lifetime_stats', value: lifetime, updated_at: new Date().toISOString() },
    { key: 'user_insights', value: vercelInsights?.insights || {}, updated_at: new Date().toISOString() }
  ];
  if (rtdbAnnouncements && typeof rtdbAnnouncements === 'object') {
    kvRows.push({ key: 'announcements', value: rtdbAnnouncements, updated_at: new Date().toISOString() });
  }
  await sb('/rest/v1/admin_kv?on_conflict=key', 'POST', kvRows);

  const supporters = Object.values(rtdbSupporters || {}).filter((s) => s && s.hash);
  if (supporters.length > 0) {
    console.log(`3. Migrating ${supporters.length} supporters...`);
    await sb(
      '/rest/v1/admin_supporters?on_conflict=hash',
      'POST',
      supporters.map((s) => ({
        hash: String(s.hash),
        identifier: String(s.identifier || ''),
        label: String(s.label || ''),
        note: String(s.note || 'Ko-fi Supporter'),
        added_at: Number(s.addedAt || Date.now()),
        updated_at: Number(s.updatedAt || Date.now())
      }))
    );
  }

  const sessions = Array.isArray(vercelSessions?.sessions) ? vercelSessions.sessions : [];
  if (sessions.length > 0) {
    console.log(`4. Migrating ${sessions.length} telemetry sessions...`);
    for (let i = 0; i < sessions.length; i += 250) {
      const chunk = sessions.slice(i, i + 250).map((s) => ({
        session_id: String(s.sessionId),
        data: s,
        last_seen: Number(s.lastSeen || 0)
      }));
      await sb('/rest/v1/telemetry_sessions?on_conflict=session_id', 'POST', chunk);
    }
  }

  const events = Array.isArray(vercelEvents?.events) ? vercelEvents.events : [];
  if (events.length > 0) {
    console.log(`5. Migrating ${events.length} telemetry events...`);
    for (let i = 0; i < events.length; i += 250) {
      const chunk = events.slice(i, i + 250).map((ev, idx) => ({
        id: String(ev.id || `migrated_ev_${i + idx}_${ev.timestamp || 0}`),
        data: ev,
        ts: Number(ev.timestamp || 0)
      }));
      await sb('/rest/v1/telemetry_events?on_conflict=id', 'POST', chunk);
    }
  }

  const errors = Array.isArray(vercelErrors?.errors) ? vercelErrors.errors : [];
  if (errors.length > 0) {
    console.log(`6. Migrating ${errors.length} telemetry errors...`);
    for (let i = 0; i < errors.length; i += 250) {
      const chunk = errors.slice(i, i + 250).map((er, idx) => ({
        id: String(er.id || `migrated_err_${i + idx}_${er.timestamp || 0}`),
        data: er,
        ts: Number(er.timestamp || 0)
      }));
      await sb('/rest/v1/telemetry_errors?on_conflict=id', 'POST', chunk);
    }
  }

  console.log('Migration complete! Lifetime streams:', lifetime.totalStreams);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
