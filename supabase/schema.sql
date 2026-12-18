-- ============================================================================
-- AYUSHFLIX COMPLETE SUPABASE SCHEMA & RPCs (Zero-Firebase Migration)
-- Paste this entire file into Supabase Dashboard -> SQL Editor -> Run
-- Safe to re-run (idempotent).
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;

CREATE SEQUENCE IF NOT EXISTS public.sync_event_seq START 1;

-- ----------------------------------------------------------------------------
-- 1. CORE ACCOUNT / SYNC / PROFILE TABLES
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.user_sync_owners (
  user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.sync_codes (
  code text PRIMARY KEY,
  owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  pin text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.linked_devices (
  id text PRIMARY KEY,
  owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  device_user_id uuid NOT NULL,
  device_name text NOT NULL DEFAULT 'Smart TV',
  linked_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.profiles (
  id text PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_index integer NOT NULL,
  name text NOT NULL DEFAULT 'Profile 1',
  avatar_color_hex text NOT NULL DEFAULT '#1E88E5',
  uses_primary_addons boolean NOT NULL DEFAULT false,
  uses_primary_plugins boolean NOT NULL DEFAULT false,
  avatar_id text,
  avatar_url text,
  profile_background_id text,
  profile_background_url text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, profile_index)
);

CREATE TABLE IF NOT EXISTS public.profile_locks (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_index integer NOT NULL,
  pin_enabled boolean NOT NULL DEFAULT true,
  pin_salt text NOT NULL,
  pin_hash text NOT NULL,
  pin_locked_until timestamptz,
  PRIMARY KEY (user_id, profile_index)
);

CREATE TABLE IF NOT EXISTS public.addons (
  id text PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  url text NOT NULL,
  name text,
  enabled boolean NOT NULL DEFAULT true,
  sort_order integer NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_addons_user_profile ON public.addons (user_id, profile_id);

CREATE TABLE IF NOT EXISTS public.plugins (
  id text PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  url text NOT NULL,
  name text,
  enabled boolean NOT NULL DEFAULT true,
  sort_order integer NOT NULL DEFAULT 0,
  repo_type text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_plugins_user_profile ON public.plugins (user_id, profile_id);

CREATE TABLE IF NOT EXISTS public.library_items (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  content_id text NOT NULL,
  content_type text NOT NULL,
  name text NOT NULL DEFAULT '',
  poster text,
  poster_shape text NOT NULL DEFAULT 'POSTER',
  background text,
  logo text,
  description text,
  release_info text,
  imdb_rating real,
  genres jsonb NOT NULL DEFAULT '[]'::jsonb,
  addon_base_url text,
  added_at bigint NOT NULL DEFAULT 0,
  deleted boolean NOT NULL DEFAULT false,
  event_id bigint NOT NULL DEFAULT nextval('public.sync_event_seq'),
  PRIMARY KEY (user_id, profile_id, content_type, content_id)
);
CREATE INDEX IF NOT EXISTS idx_library_event ON public.library_items (user_id, profile_id, event_id);

CREATE TABLE IF NOT EXISTS public.watch_progress (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  progress_key text NOT NULL,
  content_id text NOT NULL,
  content_type text NOT NULL,
  video_id text NOT NULL DEFAULT '',
  season integer,
  episode integer,
  position bigint NOT NULL DEFAULT 0,
  duration bigint NOT NULL DEFAULT 0,
  last_watched bigint NOT NULL DEFAULT 0,
  deleted boolean NOT NULL DEFAULT false,
  event_id bigint NOT NULL DEFAULT nextval('public.sync_event_seq'),
  PRIMARY KEY (user_id, profile_id, progress_key)
);
CREATE INDEX IF NOT EXISTS idx_progress_event ON public.watch_progress (user_id, profile_id, event_id);

CREATE TABLE IF NOT EXISTS public.watched_items (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  item_key text NOT NULL,
  content_id text NOT NULL,
  content_type text NOT NULL,
  title text NOT NULL DEFAULT '',
  season integer,
  episode integer,
  watched_at bigint NOT NULL DEFAULT 0,
  deleted boolean NOT NULL DEFAULT false,
  event_id bigint NOT NULL DEFAULT nextval('public.sync_event_seq'),
  PRIMARY KEY (user_id, profile_id, item_key)
);
CREATE INDEX IF NOT EXISTS idx_watched_event ON public.watched_items (user_id, profile_id, event_id);

CREATE TABLE IF NOT EXISTS public.profile_settings_blobs (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  platform text NOT NULL DEFAULT 'tv',
  settings_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id, platform)
);

CREATE TABLE IF NOT EXISTS public.home_catalog_settings (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  platform text NOT NULL DEFAULT 'home_catalog_shared',
  settings_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id, platform)
);

CREATE TABLE IF NOT EXISTS public.user_collections (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  collections_json jsonb NOT NULL DEFAULT '[]'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id)
);

CREATE TABLE IF NOT EXISTS public.media_servers (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  servers_json jsonb NOT NULL DEFAULT '[]'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id)
);

CREATE TABLE IF NOT EXISTS public.provider_credentials (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  provider text NOT NULL,
  credential_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id, provider)
);

CREATE TABLE IF NOT EXISTS public.calendar_series (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  profile_id integer NOT NULL DEFAULT 1,
  content_id text NOT NULL,
  content_type text NOT NULL DEFAULT 'series',
  name text NOT NULL DEFAULT '',
  poster text,
  background text,
  logo text,
  episodes jsonb NOT NULL DEFAULT '[]'::jsonb,
  fetched_at bigint NOT NULL DEFAULT 0,
  next_refresh_at bigint NOT NULL DEFAULT 0,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, profile_id, content_id)
);

CREATE TABLE IF NOT EXISTS public.tv_login_sessions (
  device_code text PRIMARY KEY,
  user_code text UNIQUE NOT NULL,
  device_nonce text NOT NULL DEFAULT '',
  device_name text NOT NULL DEFAULT 'Smart TV',
  device_type text NOT NULL DEFAULT 'tv',
  status text NOT NULL DEFAULT 'pending',
  approved_user_id uuid,
  approved_email text,
  access_token text,
  refresh_token text,
  expires_in bigint,
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL
);

-- ----------------------------------------------------------------------------
-- 2. WATCH PARTY TABLES
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.watch_parties (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code text UNIQUE NOT NULL,
  host_user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  host_member_id text NOT NULL,
  host_only boolean NOT NULL DEFAULT false,
  media jsonb,
  playback jsonb,
  max_members integer NOT NULL DEFAULT 5,
  ended boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.watch_party_members (
  party_id uuid NOT NULL REFERENCES public.watch_parties(id) ON DELETE CASCADE,
  id text NOT NULL,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  device_id text NOT NULL,
  display_name text NOT NULL DEFAULT 'User',
  avatar_url text,
  avatar_color text,
  profile_index integer,
  joined_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (party_id, id)
);

CREATE TABLE IF NOT EXISTS public.watch_party_messages (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  party_id uuid NOT NULL REFERENCES public.watch_parties(id) ON DELETE CASCADE,
  member_id text NOT NULL,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  name text NOT NULL DEFAULT 'Guest',
  avatar_url text,
  avatar_color text,
  body text NOT NULL,
  client_id text NOT NULL DEFAULT '',
  sent_at bigint NOT NULL
);

-- ----------------------------------------------------------------------------
-- 3. ADMIN PANEL, ANNOUNCEMENTS, SUPPORTERS & TELEMETRY TABLES
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.admin_kv (
  key text PRIMARY KEY,
  value jsonb NOT NULL DEFAULT '{}'::jsonb,
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.admin_supporters (
  hash text PRIMARY KEY,
  identifier text NOT NULL DEFAULT '',
  label text NOT NULL DEFAULT '',
  note text NOT NULL DEFAULT 'Ko-fi Supporter',
  added_at bigint NOT NULL DEFAULT 0,
  updated_at bigint NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS public.telemetry_sessions (
  session_id text PRIMARY KEY,
  data jsonb NOT NULL,
  last_seen bigint NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_telemetry_sessions_last_seen ON public.telemetry_sessions (last_seen DESC);

CREATE TABLE IF NOT EXISTS public.telemetry_events (
  id text PRIMARY KEY,
  data jsonb NOT NULL,
  ts bigint NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_telemetry_events_ts ON public.telemetry_events (ts DESC);

CREATE TABLE IF NOT EXISTS public.telemetry_errors (
  id text PRIMARY KEY,
  data jsonb NOT NULL,
  ts bigint NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_telemetry_errors_ts ON public.telemetry_errors (ts DESC);

INSERT INTO public.admin_kv (key, value) VALUES
  ('lifetime_stats', '{"totalStreams": 1000, "byApp": {"ayushflix": 1000, "ayushmuzic": 0}}'::jsonb),
  ('announcements', '{"activePopup": null, "notifications": [], "updatedAt": 0}'::jsonb),
  ('user_insights', '{}'::jsonb)
ON CONFLICT (key) DO NOTHING;

-- ----------------------------------------------------------------------------
-- 4. STORAGE BUCKET FOR AVATARS
-- ----------------------------------------------------------------------------

INSERT INTO storage.buckets (id, name, public)
VALUES ('avatars', 'avatars', true)
ON CONFLICT (id) DO UPDATE SET public = true;

DROP POLICY IF EXISTS "Public read avatars" ON storage.objects;
CREATE POLICY "Public read avatars" ON storage.objects
  FOR SELECT TO public USING (bucket_id = 'avatars');

-- ----------------------------------------------------------------------------
-- 5. HELPER FUNCTIONS
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.effective_sync_owner(p_uid uuid DEFAULT auth.uid())
RETURNS uuid
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT COALESCE(
    (SELECT owner_id FROM public.user_sync_owners WHERE user_id = p_uid),
    p_uid
  );
$$;

CREATE OR REPLACE FUNCTION public.random_short_code(p_len int DEFAULT 6)
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  chars text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  out_code text := '';
  bytes bytea := extensions.gen_random_bytes(p_len);
  i int;
BEGIN
  FOR i IN 0..(p_len - 1) LOOP
    out_code := out_code || substr(chars, (get_byte(bytes, i) % length(chars)) + 1, 1);
  END LOOP;
  RETURN out_code;
END;
$$;

CREATE OR REPLACE FUNCTION public.sha256_hex(p_input text)
RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = public, extensions
AS $$
  SELECT encode(extensions.digest(convert_to(COALESCE(p_input, ''), 'UTF8'), 'sha256'), 'hex');
$$;

-- ----------------------------------------------------------------------------
-- 6. ROW LEVEL SECURITY (RLS)
-- ----------------------------------------------------------------------------

ALTER TABLE public.user_sync_owners ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_codes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.linked_devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_locks ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.addons ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.plugins ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.library_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watch_progress ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watched_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_settings_blobs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.home_catalog_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_collections ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.media_servers ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.provider_credentials ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.calendar_series ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.tv_login_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watch_parties ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watch_party_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.watch_party_messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_kv ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_supporters ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.telemetry_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.telemetry_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.telemetry_errors ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "addons_owner_all" ON public.addons;
CREATE POLICY "addons_owner_all" ON public.addons
  FOR ALL TO authenticated
  USING (user_id = public.effective_sync_owner(auth.uid()))
  WITH CHECK (user_id = public.effective_sync_owner(auth.uid()));

DROP POLICY IF EXISTS "plugins_owner_all" ON public.plugins;
CREATE POLICY "plugins_owner_all" ON public.plugins
  FOR ALL TO authenticated
  USING (user_id = public.effective_sync_owner(auth.uid()))
  WITH CHECK (user_id = public.effective_sync_owner(auth.uid()));

DROP POLICY IF EXISTS "linked_devices_owner_all" ON public.linked_devices;
CREATE POLICY "linked_devices_owner_all" ON public.linked_devices
  FOR ALL TO authenticated
  USING (owner_id = public.effective_sync_owner(auth.uid()))
  WITH CHECK (owner_id = public.effective_sync_owner(auth.uid()));

DROP POLICY IF EXISTS "profiles_owner_all" ON public.profiles;
CREATE POLICY "profiles_owner_all" ON public.profiles
  FOR ALL TO authenticated
  USING (user_id = public.effective_sync_owner(auth.uid()))
  WITH CHECK (user_id = public.effective_sync_owner(auth.uid()));

-- Allow authenticated party members to broadcast/presence over Supabase Realtime
DROP POLICY IF EXISTS "watch_party_realtime_access" ON realtime.messages;
CREATE POLICY "watch_party_realtime_access" ON realtime.messages
  FOR ALL TO authenticated
  USING (
    realtime.topic() LIKE 'watch-party:%'
    AND EXISTS (
      SELECT 1 FROM public.watch_party_members m
      WHERE 'watch-party:' || m.party_id::text = realtime.topic()
        AND m.user_id = auth.uid()
    )
  )
  WITH CHECK (
    realtime.topic() LIKE 'watch-party:%'
    AND EXISTS (
      SELECT 1 FROM public.watch_party_members m
      WHERE 'watch-party:' || m.party_id::text = realtime.topic()
        AND m.user_id = auth.uid()
    )
  );

-- ----------------------------------------------------------------------------
-- 7. SYNC & ACCOUNT RPCs
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.get_sync_owner()
RETURNS uuid
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT public.effective_sync_owner(auth.uid());
$$;

CREATE OR REPLACE FUNCTION public.get_sync_overview()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_profiles jsonb := '{}'::jsonb;
  v_addons jsonb := '{}'::jsonb;
  v_plugins jsonb := '{}'::jsonb;
  v_lib jsonb := '{}'::jsonb;
  v_prog jsonb := '{}'::jsonb;
  v_watched jsonb := '{}'::jsonb;
BEGIN
  IF v_owner IS NULL THEN
    RAISE EXCEPTION 'Not authenticated';
  END IF;

  SELECT COALESCE(jsonb_object_agg(profile_index::text, jsonb_build_object('name', name, 'color', avatar_color_hex)), '{}'::jsonb)
  INTO v_profiles FROM public.profiles WHERE user_id = v_owner;

  SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb)
  INTO v_addons FROM (SELECT profile_id, count(*)::int AS cnt FROM public.addons WHERE user_id = v_owner GROUP BY profile_id) t;

  SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb)
  INTO v_plugins FROM (SELECT profile_id, count(*)::int AS cnt FROM public.plugins WHERE user_id = v_owner GROUP BY profile_id) t;

  SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb)
  INTO v_lib FROM (SELECT profile_id, count(*)::int AS cnt FROM public.library_items WHERE user_id = v_owner AND NOT deleted GROUP BY profile_id) t;

  SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb)
  INTO v_prog FROM (SELECT profile_id, count(*)::int AS cnt FROM public.watch_progress WHERE user_id = v_owner AND NOT deleted GROUP BY profile_id) t;

  SELECT COALESCE(jsonb_object_agg(profile_id::text, cnt), '{}'::jsonb)
  INTO v_watched FROM (SELECT profile_id, count(*)::int AS cnt FROM public.watched_items WHERE user_id = v_owner AND NOT deleted GROUP BY profile_id) t;

  RETURN jsonb_build_object(
    'addons', v_addons,
    'plugins', v_plugins,
    'library_items', v_lib,
    'watch_progress', v_prog,
    'watched_items', v_watched,
    'profiles', v_profiles
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.register_current_device(p_device_name text DEFAULT 'Smart TV')
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_owner uuid := public.effective_sync_owner(v_uid);
  v_id text := v_uid::text;
  v_now timestamptz := now();
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  INSERT INTO public.linked_devices (id, owner_id, device_user_id, device_name, linked_at)
  VALUES (v_id, v_owner, v_uid, COALESCE(NULLIF(trim(p_device_name), ''), 'Smart TV'), v_now)
  ON CONFLICT (id) DO UPDATE
    SET owner_id = EXCLUDED.owner_id,
        device_name = EXCLUDED.device_name,
        linked_at = v_now;
  RETURN jsonb_build_object(
    'id', v_id,
    'owner_id', v_owner,
    'device_user_id', v_uid,
    'device_name', COALESCE(NULLIF(trim(p_device_name), ''), 'Smart TV'),
    'linked_at', v_now
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.unlink_device(p_device_user_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM public.linked_devices WHERE owner_id = v_owner AND device_user_id = p_device_user_id;
  DELETE FROM public.user_sync_owners WHERE owner_id = v_owner AND user_id = p_device_user_id;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.generate_sync_code(p_pin text DEFAULT '')
RETURNS TABLE(code text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_code text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT sc.code INTO v_code FROM public.sync_codes sc WHERE sc.owner_id = v_owner LIMIT 1;
  IF v_code IS NULL THEN
    v_code := public.random_short_code(6);
    INSERT INTO public.sync_codes (code, owner_id, pin)
    VALUES (v_code, v_owner, COALESCE(p_pin, ''))
    ON CONFLICT DO NOTHING;
  ELSE
    UPDATE public.sync_codes SET pin = COALESCE(p_pin, pin) WHERE public.sync_codes.code = v_code;
  END IF;
  RETURN QUERY SELECT v_code;
END;
$$;

CREATE OR REPLACE FUNCTION public.get_sync_code(p_pin text DEFAULT '')
RETURNS TABLE(code text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_code text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT sc.code INTO v_code
  FROM public.sync_codes sc
  WHERE sc.owner_id = v_owner
    AND (COALESCE(p_pin, '') = '' OR sc.pin = p_pin)
  LIMIT 1;
  IF v_code IS NOT NULL THEN
    RETURN QUERY SELECT v_code;
  END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.claim_sync_code(p_code text, p_pin text DEFAULT '', p_device_name text DEFAULT 'Device')
RETURNS TABLE(result_owner_id uuid, success boolean, message text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_rec public.sync_codes%ROWTYPE;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT * INTO v_rec FROM public.sync_codes WHERE upper(code) = upper(trim(COALESCE(p_code, '')));
  IF NOT FOUND THEN
    RETURN QUERY SELECT NULL::uuid, false, 'No sync code found'::text;
    RETURN;
  END IF;
  IF COALESCE(v_rec.pin, '') <> COALESCE(p_pin, '') THEN
    RETURN QUERY SELECT NULL::uuid, false, 'Incorrect PIN'::text;
    RETURN;
  END IF;
  INSERT INTO public.user_sync_owners (user_id, owner_id, updated_at)
  VALUES (v_uid, v_rec.owner_id, now())
  ON CONFLICT (user_id) DO UPDATE SET owner_id = EXCLUDED.owner_id, updated_at = now();
  INSERT INTO public.linked_devices (id, owner_id, device_user_id, device_name, linked_at)
  VALUES (v_uid::text, v_rec.owner_id, v_uid, COALESCE(NULLIF(trim(p_device_name), ''), 'Device'), now())
  ON CONFLICT (id) DO UPDATE SET owner_id = EXCLUDED.owner_id, device_name = EXCLUDED.device_name, linked_at = now();
  RETURN QUERY SELECT v_rec.owner_id, true, 'Linked successfully'::text;
END;
$$;

-- Catalog/Membership stubs (keep returning empty cleanly so UI has zero errors)
CREATE OR REPLACE FUNCTION public.get_avatar_catalog() RETURNS jsonb LANGUAGE sql STABLE AS $$ SELECT '[]'::jsonb; $$;
CREATE OR REPLACE FUNCTION public.get_member_profile_avatar_catalog() RETURNS jsonb LANGUAGE sql STABLE AS $$ SELECT '[]'::jsonb; $$;
CREATE OR REPLACE FUNCTION public.get_member_profile_background_catalog() RETURNS jsonb LANGUAGE sql STABLE AS $$ SELECT '[]'::jsonb; $$;
CREATE OR REPLACE FUNCTION public.get_my_member_access() RETURNS jsonb LANGUAGE sql STABLE AS $$ SELECT '[]'::jsonb; $$;
CREATE OR REPLACE FUNCTION public.get_my_membership_overview() RETURNS jsonb LANGUAGE sql STABLE AS $$ SELECT '[]'::jsonb; $$;

-- Account self-deletion (replaces delete-account Edge Function)
CREATE OR REPLACE FUNCTION public.delete_my_account()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
  v_uid uuid := auth.uid();
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM auth.users WHERE id = v_uid;
  RETURN jsonb_build_object('deleted', true);
END;
$$;

-- ----------------------------------------------------------------------------
-- 8. PROFILES & PIN LOCK RPCs
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.sync_pull_profiles()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_cnt int;
  v_out jsonb;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT count(*) INTO v_cnt FROM public.profiles WHERE user_id = v_owner;
  IF v_cnt = 0 THEN
    INSERT INTO public.profiles (id, user_id, profile_index, name, avatar_color_hex)
    VALUES (v_owner::text || '_1', v_owner, 1, 'Profile 1', '#1E88E5')
    ON CONFLICT DO NOTHING;
  END IF;

  SELECT COALESCE(jsonb_agg(
    jsonb_build_object(
      'id', p.id,
      'user_id', p.user_id,
      'profile_index', p.profile_index,
      'name', p.name,
      'avatar_color_hex', p.avatar_color_hex,
      'uses_primary_addons', p.uses_primary_addons,
      'uses_primary_plugins', p.uses_primary_plugins,
      'avatar_id', p.avatar_id,
      'avatar_url', p.avatar_url,
      'profile_background_id', p.profile_background_id,
      'profile_background_url', p.profile_background_url,
      'pin_enabled', COALESCE(l.pin_enabled, false),
      'created_at', p.created_at,
      'updated_at', p.updated_at
    ) ORDER BY p.profile_index
  ), '[]'::jsonb)
  INTO v_out
  FROM public.profiles p
  LEFT JOIN public.profile_locks l ON l.user_id = p.user_id AND l.profile_index = p.profile_index
  WHERE p.user_id = v_owner;

  RETURN v_out;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_profiles(
  p_profiles jsonb,
  p_client_max_profiles int DEFAULT 8,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
  v_idx int;
  v_keep int[] := ARRAY[]::int[];
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_profiles, '[]'::jsonb)) LOOP
    v_idx := COALESCE((v_item->>'profile_index')::int, 1);
    v_keep := array_append(v_keep, v_idx);
    INSERT INTO public.profiles (
      id, user_id, profile_index, name, avatar_color_hex,
      uses_primary_addons, uses_primary_plugins,
      avatar_id, avatar_url, profile_background_id, profile_background_url,
      updated_at
    ) VALUES (
      v_owner::text || '_' || v_idx::text,
      v_owner,
      v_idx,
      COALESCE(NULLIF(v_item->>'name', ''), 'Profile ' || v_idx::text),
      COALESCE(NULLIF(v_item->>'avatar_color_hex', ''), '#1E88E5'),
      COALESCE((v_item->>'uses_primary_addons')::boolean, false),
      COALESCE((v_item->>'uses_primary_plugins')::boolean, false),
      v_item->>'avatar_id',
      v_item->>'avatar_url',
      v_item->>'profile_background_id',
      v_item->>'profile_background_url',
      now()
    )
    ON CONFLICT (user_id, profile_index) DO UPDATE SET
      name = EXCLUDED.name,
      avatar_color_hex = EXCLUDED.avatar_color_hex,
      uses_primary_addons = EXCLUDED.uses_primary_addons,
      uses_primary_plugins = EXCLUDED.uses_primary_plugins,
      avatar_id = EXCLUDED.avatar_id,
      avatar_url = EXCLUDED.avatar_url,
      profile_background_id = EXCLUDED.profile_background_id,
      profile_background_url = EXCLUDED.profile_background_url,
      updated_at = now();
  END LOOP;

  IF array_length(v_keep, 1) > 0 THEN
    DELETE FROM public.profiles WHERE user_id = v_owner AND NOT (profile_index = ANY(v_keep));
  END IF;

  RETURN public.sync_pull_profiles();
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_profile_data(
  p_profile_id int,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM public.profiles WHERE user_id = v_owner AND profile_index = p_profile_id;
  DELETE FROM public.profile_locks WHERE user_id = v_owner AND profile_index = p_profile_id;
  DELETE FROM public.addons WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.plugins WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.library_items WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.watch_progress WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.watched_items WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.profile_settings_blobs WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.home_catalog_settings WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.user_collections WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.media_servers WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.provider_credentials WHERE user_id = v_owner AND profile_id = p_profile_id;
  DELETE FROM public.calendar_series WHERE user_id = v_owner AND profile_id = p_profile_id;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_copy_profile_setup(
  p_source_profile_id int,
  p_target_profile_id int,
  p_copy_tv boolean DEFAULT true,
  p_copy_mobile boolean DEFAULT true,
  p_copy_desktop boolean DEFAULT true,
  p_copy_provider_credentials boolean DEFAULT true,
  p_replace_provider_credentials boolean DEFAULT false,
  p_origin_client_id text DEFAULT NULL
)
RETURNS TABLE(source_profile_id int, target_profile_id int, tv_status text, provider_credentials_status text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  IF p_source_profile_id <> p_target_profile_id THEN
    DELETE FROM public.addons WHERE user_id = v_owner AND profile_id = p_target_profile_id;
    INSERT INTO public.addons (id, user_id, profile_id, url, name, enabled, sort_order)
    SELECT v_owner::text || '_' || p_target_profile_id::text || '_' || sort_order::text || '_' || substr(public.sha256_hex(url), 1, 8),
           v_owner, p_target_profile_id, url, name, enabled, sort_order
    FROM public.addons WHERE user_id = v_owner AND profile_id = p_source_profile_id;

    DELETE FROM public.plugins WHERE user_id = v_owner AND profile_id = p_target_profile_id;
    INSERT INTO public.plugins (id, user_id, profile_id, url, name, enabled, sort_order, repo_type)
    SELECT v_owner::text || '_' || p_target_profile_id::text || '_' || sort_order::text || '_' || substr(public.sha256_hex(url), 1, 8),
           v_owner, p_target_profile_id, url, name, enabled, sort_order, repo_type
    FROM public.plugins WHERE user_id = v_owner AND profile_id = p_source_profile_id;

    IF p_copy_provider_credentials THEN
      IF p_replace_provider_credentials THEN
        DELETE FROM public.provider_credentials WHERE user_id = v_owner AND profile_id = p_target_profile_id;
      END IF;
      INSERT INTO public.provider_credentials (user_id, profile_id, provider, credential_json, updated_at)
      SELECT v_owner, p_target_profile_id, provider, credential_json, now()
      FROM public.provider_credentials WHERE user_id = v_owner AND profile_id = p_source_profile_id
      ON CONFLICT (user_id, profile_id, provider) DO UPDATE
        SET credential_json = EXCLUDED.credential_json, updated_at = now();
    END IF;
  END IF;
  RETURN QUERY SELECT p_source_profile_id, p_target_profile_id, 'copied'::text, 'copied'::text;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_profile_locks()
RETURNS TABLE(profile_index int, pin_enabled boolean, pin_locked_until timestamptz)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  RETURN QUERY
  SELECT l.profile_index, l.pin_enabled, l.pin_locked_until
  FROM public.profile_locks l
  WHERE l.user_id = v_owner
  ORDER BY l.profile_index;
END;
$$;

CREATE OR REPLACE FUNCTION public.set_profile_pin(
  p_profile_id int,
  p_pin text,
  p_current_pin text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_existing public.profile_locks%ROWTYPE;
  v_salt text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT * INTO v_existing FROM public.profile_locks WHERE user_id = v_owner AND profile_index = p_profile_id;
  IF FOUND AND v_existing.pin_enabled THEN
    IF trim(COALESCE(p_current_pin, '')) = '' THEN
      RAISE EXCEPTION 'Current PIN is required';
    END IF;
    IF public.sha256_hex(v_existing.pin_salt || ':' || trim(p_current_pin)) <> v_existing.pin_hash THEN
      RAISE EXCEPTION 'Current PIN is incorrect';
    END IF;
  END IF;
  v_salt := encode(extensions.gen_random_bytes(8), 'hex');
  INSERT INTO public.profile_locks (user_id, profile_index, pin_enabled, pin_salt, pin_hash, pin_locked_until)
  VALUES (v_owner, p_profile_id, true, v_salt, public.sha256_hex(v_salt || ':' || trim(COALESCE(p_pin, ''))), NULL)
  ON CONFLICT (user_id, profile_index) DO UPDATE
    SET pin_enabled = true,
        pin_salt = EXCLUDED.pin_salt,
        pin_hash = EXCLUDED.pin_hash,
        pin_locked_until = NULL;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.clear_profile_pin(
  p_profile_id int,
  p_current_pin text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_existing public.profile_locks%ROWTYPE;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT * INTO v_existing FROM public.profile_locks WHERE user_id = v_owner AND profile_index = p_profile_id;
  IF FOUND AND v_existing.pin_enabled THEN
    IF public.sha256_hex(v_existing.pin_salt || ':' || trim(COALESCE(p_current_pin, ''))) <> v_existing.pin_hash THEN
      RAISE EXCEPTION 'Incorrect PIN';
    END IF;
  END IF;
  DELETE FROM public.profile_locks WHERE user_id = v_owner AND profile_index = p_profile_id;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.clear_profile_pin_with_account_password(
  p_profile_id int,
  p_account_password text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth, extensions
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_enc text;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT encrypted_password INTO v_enc FROM auth.users WHERE id = auth.uid();
  IF v_enc IS NULL OR extensions.crypt(COALESCE(p_account_password, ''), v_enc) <> v_enc THEN
    RAISE EXCEPTION 'Invalid login credentials';
  END IF;
  DELETE FROM public.profile_locks WHERE user_id = v_owner AND profile_index = p_profile_id;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.verify_profile_pin(
  p_profile_id int,
  p_pin text DEFAULT ''
)
RETURNS TABLE(unlocked boolean, retry_after_seconds int)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_existing public.profile_locks%ROWTYPE;
  v_ok boolean := true;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT * INTO v_existing FROM public.profile_locks WHERE user_id = v_owner AND profile_index = p_profile_id;
  IF FOUND AND v_existing.pin_enabled THEN
    v_ok := (public.sha256_hex(v_existing.pin_salt || ':' || trim(COALESCE(p_pin, ''))) = v_existing.pin_hash);
  END IF;
  RETURN QUERY SELECT v_ok, 0;
END;
$$;

-- ----------------------------------------------------------------------------
-- 9. ADDONS, PLUGINS & LIBRARY/PROGRESS/WATCHED DELTA SYNC RPCs
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.sync_push_addons(
  p_profile_id int DEFAULT 1,
  p_addons jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
  v_idx int := 0;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM public.addons WHERE user_id = v_owner AND profile_id = COALESCE(p_profile_id, 1);
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_addons, '[]'::jsonb)) LOOP
    INSERT INTO public.addons (id, user_id, profile_id, url, name, enabled, sort_order, updated_at)
    VALUES (
      v_owner::text || '_' || COALESCE(p_profile_id, 1)::text || '_' || v_idx::text || '_' || substr(public.sha256_hex(v_item->>'url'), 1, 8),
      v_owner,
      COALESCE(p_profile_id, 1),
      COALESCE(v_item->>'url', ''),
      v_item->>'name',
      COALESCE((v_item->>'enabled')::boolean, true),
      COALESCE((v_item->>'sort_order')::int, v_idx),
      now()
    );
    v_idx := v_idx + 1;
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_push_plugins(
  p_profile_id int DEFAULT 1,
  p_plugins jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
  v_idx int := 0;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM public.plugins WHERE user_id = v_owner AND profile_id = COALESCE(p_profile_id, 1);
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_plugins, '[]'::jsonb)) LOOP
    INSERT INTO public.plugins (id, user_id, profile_id, url, name, enabled, sort_order, repo_type, updated_at)
    VALUES (
      v_owner::text || '_' || COALESCE(p_profile_id, 1)::text || '_' || v_idx::text || '_' || substr(public.sha256_hex(v_item->>'url'), 1, 8),
      v_owner,
      COALESCE(p_profile_id, 1),
      COALESCE(v_item->>'url', ''),
      v_item->>'name',
      COALESCE((v_item->>'enabled')::boolean, true),
      COALESCE((v_item->>'sort_order')::int, v_idx),
      v_item->>'repo_type',
      now()
    );
    v_idx := v_idx + 1;
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

-- LIBRARY SYNC
CREATE OR REPLACE FUNCTION public.sync_get_library_delta_cursor(p_profile_id int DEFAULT 1)
RETURNS bigint
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT COALESCE(MAX(event_id), 0)
  FROM public.library_items
  WHERE user_id = public.effective_sync_owner(auth.uid()) AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_library(
  p_profile_id int DEFAULT 1,
  p_limit int DEFAULT 500,
  p_offset int DEFAULT 0
)
RETURNS TABLE(
  content_id text, content_type text, name text, poster text, poster_shape text,
  background text, logo text, description text, release_info text, imdb_rating real,
  genres jsonb, addon_base_url text, added_at bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT content_id, content_type, name, poster, poster_shape, background, logo,
         description, release_info, imdb_rating, genres, addon_base_url, added_at
  FROM public.library_items
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND NOT deleted
  ORDER BY added_at DESC, content_id ASC
  LIMIT GREATEST(1, COALESCE(p_limit, 500))
  OFFSET GREATEST(0, COALESCE(p_offset, 0));
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_library_delta(
  p_profile_id int DEFAULT 1,
  p_since_event_id bigint DEFAULT 0,
  p_limit int DEFAULT 500
)
RETURNS TABLE(
  event_id bigint, operation text, content_id text, content_type text, name text,
  poster text, poster_shape text, background text, logo text, description text,
  release_info text, imdb_rating real, genres jsonb, addon_base_url text, added_at bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT event_id,
         CASE WHEN deleted THEN 'delete' ELSE 'upsert' END AS operation,
         content_id, content_type, name, poster, poster_shape, background, logo,
         description, release_info, imdb_rating, genres, addon_base_url, added_at
  FROM public.library_items
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND event_id > COALESCE(p_since_event_id, 0)
  ORDER BY event_id ASC
  LIMIT GREATEST(1, COALESCE(p_limit, 500));
$$;

CREATE OR REPLACE FUNCTION public.sync_push_library_items(
  p_profile_id int DEFAULT 1,
  p_items jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_items, '[]'::jsonb)) LOOP
    INSERT INTO public.library_items (
      user_id, profile_id, content_id, content_type, name, poster, poster_shape,
      background, logo, description, release_info, imdb_rating, genres,
      addon_base_url, added_at, deleted, event_id
    ) VALUES (
      v_owner,
      COALESCE(p_profile_id, 1),
      COALESCE(v_item->>'content_id', ''),
      COALESCE(v_item->>'content_type', 'movie'),
      COALESCE(v_item->>'name', ''),
      v_item->>'poster',
      COALESCE(NULLIF(v_item->>'poster_shape', ''), 'POSTER'),
      v_item->>'background',
      v_item->>'logo',
      v_item->>'description',
      v_item->>'release_info',
      (v_item->>'imdb_rating')::real,
      COALESCE(v_item->'genres', '[]'::jsonb),
      v_item->>'addon_base_url',
      COALESCE((v_item->>'added_at')::bigint, 0),
      false,
      nextval('public.sync_event_seq')
    )
    ON CONFLICT (user_id, profile_id, content_type, content_id) DO UPDATE SET
      name = EXCLUDED.name, poster = EXCLUDED.poster, poster_shape = EXCLUDED.poster_shape,
      background = EXCLUDED.background, logo = EXCLUDED.logo, description = EXCLUDED.description,
      release_info = EXCLUDED.release_info, imdb_rating = EXCLUDED.imdb_rating,
      genres = EXCLUDED.genres, addon_base_url = EXCLUDED.addon_base_url,
      added_at = EXCLUDED.added_at, deleted = false, event_id = nextval('public.sync_event_seq');
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_library_items(
  p_profile_id int DEFAULT 1,
  p_keys jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_k jsonb;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_k IN SELECT * FROM jsonb_array_elements(COALESCE(p_keys, '[]'::jsonb)) LOOP
    INSERT INTO public.library_items (user_id, profile_id, content_id, content_type, deleted, event_id)
    VALUES (v_owner, COALESCE(p_profile_id, 1), COALESCE(v_k->>'content_id', ''), COALESCE(v_k->>'content_type', 'movie'), true, nextval('public.sync_event_seq'))
    ON CONFLICT (user_id, profile_id, content_type, content_id) DO UPDATE
      SET deleted = true, event_id = nextval('public.sync_event_seq');
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

-- WATCH PROGRESS (CONTINUE WATCHING) SYNC
CREATE OR REPLACE FUNCTION public.sync_get_watch_progress_delta_cursor(p_profile_id int DEFAULT 1)
RETURNS bigint
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT COALESCE(MAX(event_id), 0)
  FROM public.watch_progress
  WHERE user_id = public.effective_sync_owner(auth.uid()) AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watch_progress(
  p_profile_id int DEFAULT 1,
  p_limit int DEFAULT 2000,
  p_since_last_watched bigint DEFAULT NULL
)
RETURNS TABLE(
  progress_key text, content_id text, content_type text, video_id text,
  season int, episode int, "position" bigint, duration bigint, last_watched bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT progress_key, content_id, content_type, video_id, season, episode, position, duration, last_watched
  FROM public.watch_progress
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND NOT deleted
    AND (p_since_last_watched IS NULL OR last_watched >= p_since_last_watched)
  ORDER BY last_watched DESC
  LIMIT GREATEST(1, COALESCE(p_limit, 2000));
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watch_progress_delta(
  p_profile_id int DEFAULT 1,
  p_since_event_id bigint DEFAULT 0,
  p_limit int DEFAULT 500
)
RETURNS TABLE(
  event_id bigint, operation text, progress_key text, content_id text, content_type text,
  video_id text, season int, episode int, "position" bigint, duration bigint, last_watched bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT event_id,
         CASE WHEN deleted THEN 'delete' ELSE 'upsert' END AS operation,
         progress_key, content_id, content_type, video_id, season, episode, position, duration, last_watched
  FROM public.watch_progress
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND event_id > COALESCE(p_since_event_id, 0)
  ORDER BY event_id ASC
  LIMIT GREATEST(1, COALESCE(p_limit, 500));
$$;

CREATE OR REPLACE FUNCTION public.sync_push_watch_progress(
  p_profile_id int DEFAULT 1,
  p_entries jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
  v_key text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_entries, '[]'::jsonb)) LOOP
    v_key := COALESCE(NULLIF(v_item->>'progress_key', ''), v_item->>'content_id');
    INSERT INTO public.watch_progress (
      user_id, profile_id, progress_key, content_id, content_type, video_id,
      season, episode, position, duration, last_watched, deleted, event_id
    ) VALUES (
      v_owner,
      COALESCE(p_profile_id, 1),
      v_key,
      COALESCE(v_item->>'content_id', ''),
      COALESCE(v_item->>'content_type', 'movie'),
      COALESCE(v_item->>'video_id', ''),
      (v_item->>'season')::int,
      (v_item->>'episode')::int,
      COALESCE((v_item->>'position')::bigint, 0),
      COALESCE((v_item->>'duration')::bigint, 0),
      COALESCE((v_item->>'last_watched')::bigint, 0),
      false,
      nextval('public.sync_event_seq')
    )
    ON CONFLICT (user_id, profile_id, progress_key) DO UPDATE SET
      content_id = EXCLUDED.content_id,
      content_type = EXCLUDED.content_type,
      video_id = EXCLUDED.video_id,
      season = EXCLUDED.season,
      episode = EXCLUDED.episode,
      position = EXCLUDED.position,
      duration = EXCLUDED.duration,
      last_watched = EXCLUDED.last_watched,
      deleted = false,
      event_id = nextval('public.sync_event_seq');
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_watch_progress(
  p_profile_id int DEFAULT 1,
  p_keys jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_k jsonb;
  v_pk text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_k IN SELECT * FROM jsonb_array_elements(COALESCE(p_keys, '[]'::jsonb)) LOOP
    v_pk := CASE
      WHEN jsonb_typeof(v_k) = 'string' THEN v_k #>> '{}'
      ELSE COALESCE(v_k->>'progress_key', '')
    END;
    IF v_pk <> '' THEN
      INSERT INTO public.watch_progress (user_id, profile_id, progress_key, content_id, content_type, deleted, event_id)
      VALUES (v_owner, COALESCE(p_profile_id, 1), v_pk, v_pk, 'movie', true, nextval('public.sync_event_seq'))
      ON CONFLICT (user_id, profile_id, progress_key) DO UPDATE
        SET deleted = true, event_id = nextval('public.sync_event_seq');
    END IF;
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

-- WATCHED ITEMS SYNC
CREATE OR REPLACE FUNCTION public.sync_get_watched_items_delta_cursor(p_profile_id int DEFAULT 1)
RETURNS bigint
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT COALESCE(MAX(event_id), 0)
  FROM public.watched_items
  WHERE user_id = public.effective_sync_owner(auth.uid()) AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watched_items(
  p_profile_id int DEFAULT 1,
  p_page int DEFAULT 1,
  p_page_size int DEFAULT 500
)
RETURNS TABLE(
  content_id text, content_type text, title text, season int, episode int, watched_at bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT content_id, content_type, title, season, episode, watched_at
  FROM public.watched_items
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND NOT deleted
  ORDER BY watched_at DESC
  LIMIT GREATEST(1, COALESCE(p_page_size, 500))
  OFFSET (GREATEST(1, COALESCE(p_page, 1)) - 1) * GREATEST(1, COALESCE(p_page_size, 500));
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_watched_items_delta(
  p_profile_id int DEFAULT 1,
  p_since_event_id bigint DEFAULT 0,
  p_limit int DEFAULT 500
)
RETURNS TABLE(
  event_id bigint, operation text, content_id text, content_type text,
  title text, season int, episode int, watched_at bigint
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT event_id,
         CASE WHEN deleted THEN 'delete' ELSE 'upsert' END AS operation,
         content_id, content_type, title, season, episode, watched_at
  FROM public.watched_items
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND event_id > COALESCE(p_since_event_id, 0)
  ORDER BY event_id ASC
  LIMIT GREATEST(1, COALESCE(p_limit, 500));
$$;

CREATE OR REPLACE FUNCTION public.sync_push_watched_items(
  p_profile_id int DEFAULT 1,
  p_items jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
  v_key text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_items, '[]'::jsonb)) LOOP
    v_key := COALESCE(v_item->>'content_id', '') || '|' || COALESCE(v_item->>'season', '') || '|' || COALESCE(v_item->>'episode', '');
    INSERT INTO public.watched_items (
      user_id, profile_id, item_key, content_id, content_type, title, season, episode, watched_at, deleted, event_id
    ) VALUES (
      v_owner,
      COALESCE(p_profile_id, 1),
      v_key,
      COALESCE(v_item->>'content_id', ''),
      COALESCE(v_item->>'content_type', 'movie'),
      COALESCE(v_item->>'title', ''),
      (v_item->>'season')::int,
      (v_item->>'episode')::int,
      COALESCE((v_item->>'watched_at')::bigint, 0),
      false,
      nextval('public.sync_event_seq')
    )
    ON CONFLICT (user_id, profile_id, item_key) DO UPDATE SET
      content_type = EXCLUDED.content_type,
      title = EXCLUDED.title,
      watched_at = EXCLUDED.watched_at,
      deleted = false,
      event_id = nextval('public.sync_event_seq');
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_delete_watched_items(
  p_profile_id int DEFAULT 1,
  p_keys jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_k jsonb;
  v_key text;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  FOR v_k IN SELECT * FROM jsonb_array_elements(COALESCE(p_keys, '[]'::jsonb)) LOOP
    v_key := COALESCE(v_k->>'content_id', '') || '|' || COALESCE(v_k->>'season', '') || '|' || COALESCE(v_k->>'episode', '');
    INSERT INTO public.watched_items (user_id, profile_id, item_key, content_id, content_type, season, episode, deleted, event_id)
    VALUES (v_owner, COALESCE(p_profile_id, 1), v_key, COALESCE(v_k->>'content_id', ''), 'movie', (v_k->>'season')::int, (v_k->>'episode')::int, true, nextval('public.sync_event_seq'))
    ON CONFLICT (user_id, profile_id, item_key) DO UPDATE
      SET deleted = true, event_id = nextval('public.sync_event_seq');
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

-- ----------------------------------------------------------------------------
-- 10. SETTINGS BLOBS, COLLECTIONS, MEDIA SERVERS, CREDENTIALS, CALENDAR
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.sync_pull_profile_settings_blob(
  p_profile_id int DEFAULT 1,
  p_platform text DEFAULT 'tv'
)
RETURNS TABLE(profile_id int, settings_json jsonb, updated_at timestamptz)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT profile_id, settings_json, updated_at
  FROM public.profile_settings_blobs
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND platform = COALESCE(NULLIF(p_platform, ''), 'tv');
$$;

CREATE OR REPLACE FUNCTION public.sync_push_profile_settings_blob(
  p_profile_id int DEFAULT 1,
  p_settings_json jsonb DEFAULT '{}'::jsonb,
  p_platform text DEFAULT 'tv',
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  INSERT INTO public.profile_settings_blobs (user_id, profile_id, platform, settings_json, updated_at)
  VALUES (v_owner, COALESCE(p_profile_id, 1), COALESCE(NULLIF(p_platform, ''), 'tv'), COALESCE(p_settings_json, '{}'::jsonb), now())
  ON CONFLICT (user_id, profile_id, platform) DO UPDATE
    SET settings_json = EXCLUDED.settings_json, updated_at = now();
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_home_catalog_settings(
  p_profile_id int DEFAULT 1,
  p_platform text DEFAULT 'home_catalog_shared'
)
RETURNS TABLE(profile_id int, settings_json jsonb, updated_at timestamptz)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT profile_id, settings_json, updated_at
  FROM public.home_catalog_settings
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1)
    AND platform = COALESCE(NULLIF(p_platform, ''), 'home_catalog_shared');
$$;

CREATE OR REPLACE FUNCTION public.sync_push_home_catalog_settings(
  p_profile_id int DEFAULT 1,
  p_settings_json jsonb DEFAULT '{}'::jsonb,
  p_platform text DEFAULT 'home_catalog_shared',
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  INSERT INTO public.home_catalog_settings (user_id, profile_id, platform, settings_json, updated_at)
  VALUES (v_owner, COALESCE(p_profile_id, 1), COALESCE(NULLIF(p_platform, ''), 'home_catalog_shared'), COALESCE(p_settings_json, '{}'::jsonb), now())
  ON CONFLICT (user_id, profile_id, platform) DO UPDATE
    SET settings_json = EXCLUDED.settings_json, updated_at = now();
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_collections(p_profile_id int DEFAULT 1)
RETURNS TABLE(profile_id int, collections_json jsonb, updated_at timestamptz)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT profile_id, collections_json, updated_at
  FROM public.user_collections
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_collections(
  p_profile_id int DEFAULT 1,
  p_collections_json jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  INSERT INTO public.user_collections (user_id, profile_id, collections_json, updated_at)
  VALUES (v_owner, COALESCE(p_profile_id, 1), COALESCE(p_collections_json, '[]'::jsonb), now())
  ON CONFLICT (user_id, profile_id) DO UPDATE
    SET collections_json = EXCLUDED.collections_json, updated_at = now();
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_media_servers(p_profile_id int DEFAULT 1)
RETURNS TABLE(servers_json jsonb, updated_at timestamptz)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT servers_json, updated_at
  FROM public.media_servers
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_media_servers(
  p_profile_id int DEFAULT 1,
  p_servers jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  INSERT INTO public.media_servers (user_id, profile_id, servers_json, updated_at)
  VALUES (v_owner, COALESCE(p_profile_id, 1), COALESCE(p_servers, '[]'::jsonb), now())
  ON CONFLICT (user_id, profile_id) DO UPDATE
    SET servers_json = EXCLUDED.servers_json, updated_at = now();
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_provider_credentials(p_profile_id int DEFAULT 1)
RETURNS TABLE(provider text, credential_json jsonb, updated_at timestamptz)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT provider, credential_json, updated_at
  FROM public.provider_credentials
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_provider_credentials(
  p_profile_id int DEFAULT 1,
  p_credentials jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM public.provider_credentials WHERE user_id = v_owner AND profile_id = COALESCE(p_profile_id, 1);
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_credentials, '[]'::jsonb)) LOOP
    INSERT INTO public.provider_credentials (user_id, profile_id, provider, credential_json, updated_at)
    VALUES (
      v_owner,
      COALESCE(p_profile_id, 1),
      COALESCE(v_item->>'provider', ''),
      COALESCE(v_item->'credential_json', '{}'::jsonb),
      now()
    )
    ON CONFLICT (user_id, profile_id, provider) DO UPDATE
      SET credential_json = EXCLUDED.credential_json, updated_at = now();
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_seed_provider_credentials(
  p_profile_id int DEFAULT 1,
  p_credentials jsonb DEFAULT '[]'::jsonb,
  p_origin_client_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_cnt int;
BEGIN
  SELECT count(*) INTO v_cnt FROM public.provider_credentials
  WHERE user_id = public.effective_sync_owner(auth.uid()) AND profile_id = COALESCE(p_profile_id, 1);
  IF v_cnt = 0 THEN
    RETURN public.sync_push_provider_credentials(p_profile_id, p_credentials, p_origin_client_id);
  END IF;
  RETURN '[]'::jsonb;
END;
$$;

CREATE OR REPLACE FUNCTION public.sync_pull_calendar_series(
  p_profile_id int DEFAULT 1,
  p_since text DEFAULT NULL
)
RETURNS TABLE(
  content_id text, content_type text, name text, poster text, background text,
  logo text, episodes jsonb, fetched_at bigint, next_refresh_at bigint, updated_at timestamptz
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT content_id, content_type, name, poster, background, logo, episodes, fetched_at, next_refresh_at, updated_at
  FROM public.calendar_series
  WHERE user_id = public.effective_sync_owner(auth.uid())
    AND profile_id = COALESCE(p_profile_id, 1);
$$;

CREATE OR REPLACE FUNCTION public.sync_push_calendar_series(
  p_profile_id int DEFAULT 1,
  p_series jsonb DEFAULT '[]'::jsonb
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(auth.uid());
  v_item jsonb;
BEGIN
  IF v_owner IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  DELETE FROM public.calendar_series WHERE user_id = v_owner AND profile_id = COALESCE(p_profile_id, 1);
  FOR v_item IN SELECT * FROM jsonb_array_elements(COALESCE(p_series, '[]'::jsonb)) LOOP
    INSERT INTO public.calendar_series (
      user_id, profile_id, content_id, content_type, name, poster, background, logo, episodes, fetched_at, next_refresh_at, updated_at
    ) VALUES (
      v_owner, COALESCE(p_profile_id, 1),
      COALESCE(v_item->>'content_id', v_item->>'contentId', ''),
      COALESCE(v_item->>'content_type', v_item->>'contentType', 'series'),
      COALESCE(v_item->>'name', ''),
      v_item->>'poster', v_item->>'background', v_item->>'logo',
      COALESCE(v_item->'episodes', '[]'::jsonb),
      COALESCE((v_item->>'fetched_at')::bigint, (v_item->>'fetchedAt')::bigint, 0),
      COALESCE((v_item->>'next_refresh_at')::bigint, (v_item->>'nextRefreshAt')::bigint, 0),
      now()
    )
    ON CONFLICT (user_id, profile_id, content_id) DO UPDATE SET
      episodes = EXCLUDED.episodes, fetched_at = EXCLUDED.fetched_at,
      next_refresh_at = EXCLUDED.next_refresh_at, updated_at = now();
  END LOOP;
  RETURN '[]'::jsonb;
END;
$$;

-- ----------------------------------------------------------------------------
-- 11. TV / DEVICE LOGIN RPCs
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.start_device_login_session(
  p_device_nonce text DEFAULT '',
  p_redirect_base_url text DEFAULT 'https://ayushflix-admin-panel.vercel.app/link',
  p_device_name text DEFAULT 'Device',
  p_device_type text DEFAULT 'tv'
)
RETURNS TABLE(
  device_code text, user_code text, code text, web_url text,
  verification_uri text, verification_uri_complete text, expires_at timestamptz,
  poll_interval_seconds int, legacy boolean
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_dc text := encode(extensions.gen_random_bytes(12), 'hex');
  v_uc text := public.random_short_code(6);
  v_exp timestamptz := now() + interval '10 minutes';
  v_base text := rtrim(COALESCE(NULLIF(trim(p_redirect_base_url), ''), 'https://ayushflix-admin-panel.vercel.app/link'), '/');
  v_full text := v_base || '?code=' || v_uc;
BEGIN
  INSERT INTO public.tv_login_sessions (device_code, user_code, device_nonce, device_name, device_type, status, expires_at)
  VALUES (v_dc, v_uc, COALESCE(p_device_nonce, ''), COALESCE(p_device_name, 'Device'), COALESCE(p_device_type, 'tv'), 'pending', v_exp);
  RETURN QUERY SELECT v_dc, v_uc, v_uc, v_full, v_base, v_full, v_exp, 3, false;
END;
$$;

CREATE OR REPLACE FUNCTION public.start_tv_login_session(
  p_device_nonce text DEFAULT '',
  p_redirect_base_url text DEFAULT 'https://ayushflix-admin-panel.vercel.app/link',
  p_device_name text DEFAULT 'Smart TV',
  p_device_type text DEFAULT 'tv'
)
RETURNS TABLE(
  device_code text, user_code text, code text, web_url text,
  verification_uri text, verification_uri_complete text, expires_at timestamptz,
  poll_interval_seconds int, legacy boolean
)
LANGUAGE sql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
  SELECT * FROM public.start_device_login_session(p_device_nonce, p_redirect_base_url, p_device_name, p_device_type);
$$;

CREATE OR REPLACE FUNCTION public.poll_tv_login_session(
  p_code text,
  p_device_nonce text DEFAULT ''
)
RETURNS TABLE(status text, expires_at timestamptz, poll_interval_seconds int)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_rec public.tv_login_sessions%ROWTYPE;
BEGIN
  SELECT * INTO v_rec
  FROM public.tv_login_sessions
  WHERE device_code = trim(COALESCE(p_code, '')) OR upper(user_code) = upper(trim(COALESCE(p_code, '')))
  LIMIT 1;
  IF NOT FOUND OR now() > v_rec.expires_at THEN
    RETURN QUERY SELECT 'expired'::text, COALESCE(v_rec.expires_at, now()), 3;
    RETURN;
  END IF;
  RETURN QUERY SELECT v_rec.status, v_rec.expires_at, 3;
END;
$$;

CREATE OR REPLACE FUNCTION public.approve_tv_login_session(
  p_user_code text,
  p_access_token text,
  p_refresh_token text,
  p_expires_in bigint DEFAULT 3600
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_rec public.tv_login_sessions%ROWTYPE;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
  SELECT * INTO v_rec FROM public.tv_login_sessions
  WHERE upper(user_code) = upper(trim(COALESCE(p_user_code, '')))
  LIMIT 1;
  IF NOT FOUND OR now() > v_rec.expires_at THEN
    RETURN jsonb_build_object('success', false, 'error', 'Code expired or invalid');
  END IF;
  UPDATE public.tv_login_sessions
  SET status = 'approved',
      approved_user_id = v_uid,
      access_token = p_access_token,
      refresh_token = p_refresh_token,
      expires_in = COALESCE(p_expires_in, 3600)
  WHERE device_code = v_rec.device_code;
  RETURN jsonb_build_object('success', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.exchange_tv_login_session(
  p_code text,
  p_device_nonce text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_rec public.tv_login_sessions%ROWTYPE;
BEGIN
  SELECT * INTO v_rec FROM public.tv_login_sessions
  WHERE device_code = trim(COALESCE(p_code, ''))
    AND status = 'approved'
    AND (device_nonce = '' OR device_nonce = COALESCE(p_device_nonce, ''))
    AND now() <= expires_at
  LIMIT 1;
  IF NOT FOUND OR v_rec.access_token IS NULL THEN
    RAISE EXCEPTION 'Session not approved or expired';
  END IF;
  UPDATE public.tv_login_sessions SET status = 'consumed', access_token = NULL, refresh_token = NULL WHERE device_code = v_rec.device_code;
  RETURN jsonb_build_object(
    'access_token', v_rec.access_token,
    'refresh_token', v_rec.refresh_token,
    'token_type', 'bearer',
    'expires_in', COALESCE(v_rec.expires_in, 3600)
  );
END;
$$;

-- ----------------------------------------------------------------------------
-- 12. WATCH PARTY RPCs
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.watch_party_enabled()
RETURNS boolean
LANGUAGE sql STABLE AS $$ SELECT true; $$;

CREATE OR REPLACE FUNCTION public.watch_party_clock()
RETURNS bigint
LANGUAGE sql STABLE AS $$ SELECT (extract(epoch from clock_timestamp()) * 1000)::bigint; $$;

CREATE OR REPLACE FUNCTION public._build_party_snapshot(p_party_id uuid, p_member_id text DEFAULT NULL)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_party public.watch_parties%ROWTYPE;
  v_members jsonb;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE id = p_party_id;
  IF NOT FOUND OR v_party.ended THEN
    RETURN jsonb_build_object('error', 'party_ended');
  END IF;

  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'id', m.id,
    'display_name', m.display_name,
    'avatar_url', m.avatar_url,
    'avatar_color', m.avatar_color
  ) ORDER BY m.joined_at), '[]'::jsonb)
  INTO v_members
  FROM public.watch_party_members m
  WHERE m.party_id = p_party_id;

  RETURN jsonb_build_object(
    'party', jsonb_build_object(
      'id', v_party.id::text,
      'code', v_party.code,
      'host_member_id', v_party.host_member_id,
      'host_only', v_party.host_only,
      'media', v_party.media,
      'playback', v_party.playback,
      'max_members', v_party.max_members
    ),
    'members', v_members,
    'member_id', p_member_id,
    'server_time_ms', public.watch_party_clock()
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_create(
  p_device_id text,
  p_display_name text DEFAULT 'User',
  p_avatar_url text DEFAULT NULL,
  p_avatar_color text DEFAULT NULL,
  p_profile_index int DEFAULT NULL,
  p_media jsonb DEFAULT NULL,
  p_playback jsonb DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_pid uuid := gen_random_uuid();
  v_code text := public.random_short_code(6);
  v_mid text := 'm_' || substr(public.sha256_hex(v_uid::text || ':' || COALESCE(p_device_id, '')), 1, 12);
BEGIN
  IF v_uid IS NULL THEN RETURN jsonb_build_object('error', 'unauthorized'); END IF;

  INSERT INTO public.watch_parties (id, code, host_user_id, host_member_id, host_only, media, playback)
  VALUES (v_pid, v_code, v_uid, v_mid, false, p_media, p_playback);

  INSERT INTO public.watch_party_members (party_id, id, user_id, device_id, display_name, avatar_url, avatar_color, profile_index)
  VALUES (v_pid, v_mid, v_uid, COALESCE(p_device_id, ''), COALESCE(NULLIF(p_display_name, ''), 'User'), p_avatar_url, p_avatar_color, p_profile_index);

  RETURN public._build_party_snapshot(v_pid, v_mid);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_join(
  p_code text,
  p_device_id text,
  p_display_name text DEFAULT 'User',
  p_avatar_url text DEFAULT NULL,
  p_avatar_color text DEFAULT NULL,
  p_profile_index int DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_party public.watch_parties%ROWTYPE;
  v_mid text := 'm_' || substr(public.sha256_hex(v_uid::text || ':' || COALESCE(p_device_id, '')), 1, 12);
  v_cnt int;
BEGIN
  IF v_uid IS NULL THEN RETURN jsonb_build_object('error', 'unauthorized'); END IF;
  SELECT * INTO v_party FROM public.watch_parties WHERE upper(code) = upper(trim(COALESCE(p_code, ''))) LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'party_not_found'); END IF;
  IF v_party.ended THEN RETURN jsonb_build_object('error', 'party_ended'); END IF;

  SELECT count(*) INTO v_cnt FROM public.watch_party_members WHERE party_id = v_party.id AND id <> v_mid;
  IF v_cnt >= v_party.max_members THEN
    RETURN jsonb_build_object('error', 'party_full');
  END IF;

  INSERT INTO public.watch_party_members (party_id, id, user_id, device_id, display_name, avatar_url, avatar_color, profile_index, last_seen_at)
  VALUES (v_party.id, v_mid, v_uid, COALESCE(p_device_id, ''), COALESCE(NULLIF(p_display_name, ''), 'User'), p_avatar_url, p_avatar_color, p_profile_index, now())
  ON CONFLICT (party_id, id) DO UPDATE SET
    display_name = EXCLUDED.display_name,
    avatar_url = EXCLUDED.avatar_url,
    avatar_color = EXCLUDED.avatar_color,
    profile_index = EXCLUDED.profile_index,
    last_seen_at = now();

  RETURN public._build_party_snapshot(v_party.id, v_mid);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_link_profile(
  p_device_id text,
  p_profile_index int DEFAULT 1,
  p_member_id text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_member public.watch_party_members%ROWTYPE;
BEGIN
  IF v_uid IS NULL THEN RETURN jsonb_build_object('error', 'party_not_found'); END IF;
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE user_id = v_uid
    AND (id = p_member_id OR device_id = COALESCE(p_device_id, ''))
  ORDER BY last_seen_at DESC LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'party_not_found'); END IF;
  UPDATE public.watch_party_members SET profile_index = p_profile_index, last_seen_at = now()
  WHERE party_id = v_member.party_id AND id = v_member.id;
  RETURN public._build_party_snapshot(v_member.party_id, v_member.id);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_preview(p_code text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_party public.watch_parties%ROWTYPE;
  v_host public.watch_party_members%ROWTYPE;
  v_cnt int;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE upper(code) = upper(trim(COALESCE(p_code, ''))) LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'party_not_found'); END IF;
  IF v_party.ended THEN RETURN jsonb_build_object('error', 'party_ended'); END IF;
  SELECT * INTO v_host FROM public.watch_party_members WHERE party_id = v_party.id AND id = v_party.host_member_id;
  SELECT count(*) INTO v_cnt FROM public.watch_party_members WHERE party_id = v_party.id;
  RETURN jsonb_build_object(
    'media', v_party.media,
    'host', jsonb_build_object('id', v_host.id, 'display_name', v_host.display_name, 'avatar_url', v_host.avatar_url, 'avatar_color', v_host.avatar_color),
    'members', v_cnt,
    'max_members', v_party.max_members
  );
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_heartbeat(p_party_id uuid, p_device_id text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_member public.watch_party_members%ROWTYPE;
BEGIN
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'not_member'); END IF;
  UPDATE public.watch_party_members SET last_seen_at = now() WHERE party_id = p_party_id AND id = v_member.id;
  RETURN public._build_party_snapshot(p_party_id, v_member.id);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_update(
  p_party_id uuid,
  p_device_id text,
  p_media jsonb DEFAULT NULL,
  p_playback jsonb DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_party public.watch_parties%ROWTYPE;
  v_member public.watch_party_members%ROWTYPE;
  v_is_host boolean;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE id = p_party_id;
  IF NOT FOUND OR v_party.ended THEN RETURN jsonb_build_object('error', 'party_ended'); END IF;
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'not_member'); END IF;
  v_is_host := (v_member.id = v_party.host_member_id);

  UPDATE public.watch_parties
  SET media = CASE WHEN v_is_host AND p_media IS NOT NULL THEN p_media ELSE media END,
      playback = CASE WHEN (NOT host_only OR v_is_host) AND p_playback IS NOT NULL THEN p_playback ELSE playback END,
      updated_at = now()
  WHERE id = p_party_id;

  RETURN public._build_party_snapshot(p_party_id, v_member.id);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_leave(p_party_id uuid, p_device_id text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
BEGIN
  DELETE FROM public.watch_party_members WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '');
  RETURN jsonb_build_object('ok', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_end(p_party_id uuid, p_device_id text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_party public.watch_parties%ROWTYPE;
  v_member public.watch_party_members%ROWTYPE;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE id = p_party_id;
  IF NOT FOUND THEN RETURN jsonb_build_object('ok', true); END IF;
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;
  IF NOT FOUND OR v_member.id <> v_party.host_member_id THEN
    RETURN jsonb_build_object('error', 'not_host');
  END IF;
  UPDATE public.watch_parties SET ended = true, updated_at = now() WHERE id = p_party_id;
  RETURN jsonb_build_object('ok', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_set_host_only(p_party_id uuid, p_device_id text, p_host_only boolean)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_party public.watch_parties%ROWTYPE;
  v_member public.watch_party_members%ROWTYPE;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE id = p_party_id;
  IF NOT FOUND OR v_party.ended THEN RETURN jsonb_build_object('error', 'party_ended'); END IF;
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'not_member'); END IF;
  IF v_member.id <> v_party.host_member_id THEN RETURN jsonb_build_object('error', 'not_host'); END IF;
  UPDATE public.watch_parties SET host_only = COALESCE(p_host_only, false), updated_at = now() WHERE id = p_party_id;
  RETURN public._build_party_snapshot(p_party_id, v_member.id);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_remove_member(p_party_id uuid, p_device_id text, p_member_id text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_party public.watch_parties%ROWTYPE;
  v_member public.watch_party_members%ROWTYPE;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE id = p_party_id;
  IF NOT FOUND OR v_party.ended THEN RETURN jsonb_build_object('error', 'party_ended'); END IF;
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'not_member'); END IF;
  IF v_member.id <> v_party.host_member_id THEN RETURN jsonb_build_object('error', 'not_host'); END IF;
  IF p_member_id IS NOT NULL AND p_member_id <> v_party.host_member_id THEN
    DELETE FROM public.watch_party_members WHERE party_id = p_party_id AND id = p_member_id;
  END IF;
  RETURN public._build_party_snapshot(p_party_id, v_member.id);
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_send_message(
  p_party_id uuid,
  p_device_id text,
  p_body text,
  p_client_id text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_party public.watch_parties%ROWTYPE;
  v_member public.watch_party_members%ROWTYPE;
  v_now bigint := public.watch_party_clock();
  v_id bigint;
BEGIN
  SELECT * INTO v_party FROM public.watch_parties WHERE id = p_party_id;
  IF NOT FOUND OR v_party.ended THEN RETURN jsonb_build_object('error', 'party_ended'); END IF;
  SELECT * INTO v_member FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;
  IF NOT FOUND THEN RETURN jsonb_build_object('error', 'not_member'); END IF;

  INSERT INTO public.watch_party_messages (party_id, member_id, user_id, name, avatar_url, avatar_color, body, client_id, sent_at)
  VALUES (p_party_id, v_member.id, v_uid, v_member.display_name, v_member.avatar_url, v_member.avatar_color, COALESCE(p_body, ''), COALESCE(p_client_id, ''), v_now)
  RETURNING id INTO v_id;

  RETURN jsonb_build_object('message', jsonb_build_object(
    'id', v_id,
    'member_id', v_member.id,
    'name', v_member.display_name,
    'avatar_url', v_member.avatar_url,
    'avatar_color', v_member.avatar_color,
    'body', COALESCE(p_body, ''),
    'client_id', COALESCE(p_client_id, ''),
    'sent_at', v_now,
    'mine', true
  ));
END;
$$;

CREATE OR REPLACE FUNCTION public.watch_party_list_messages(
  p_party_id uuid,
  p_device_id text,
  p_after bigint DEFAULT 0
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_self_id text;
  v_msgs jsonb;
BEGIN
  SELECT id INTO v_self_id FROM public.watch_party_members
  WHERE party_id = p_party_id AND user_id = v_uid AND device_id = COALESCE(p_device_id, '') LIMIT 1;

  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'id', m.id,
    'member_id', m.member_id,
    'name', m.name,
    'avatar_url', m.avatar_url,
    'avatar_color', m.avatar_color,
    'body', m.body,
    'client_id', m.client_id,
    'sent_at', m.sent_at,
    'mine', (v_self_id IS NOT NULL AND m.member_id = v_self_id)
  ) ORDER BY m.id ASC), '[]'::jsonb)
  INTO v_msgs
  FROM public.watch_party_messages m
  WHERE m.party_id = p_party_id AND m.id > COALESCE(p_after, 0);

  RETURN jsonb_build_object('messages', v_msgs);
END;
$$;

-- ----------------------------------------------------------------------------
-- 13. ADMIN PANEL, ANNOUNCEMENTS & SUPPORTERS RPCs
-- ----------------------------------------------------------------------------

-- Public read-only popup & notification feed (used by Mobile, TV, Desktop, WebTV)
CREATE OR REPLACE FUNCTION public.get_admin_announcements()
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT COALESCE(
    (SELECT value FROM public.admin_kv WHERE key = 'announcements'),
    '{"activePopup": null, "notifications": [], "updatedAt": 0}'::jsonb
  );
$$;

-- Public hash check for donor/supporter popup suppression (returns true if any sha256 hash matches)
CREATE OR REPLACE FUNCTION public.check_supporter_hashes(p_hashes text[])
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.admin_supporters WHERE hash = ANY(COALESCE(p_hashes, ARRAY[]::text[]))
  );
$$;

-- Admin-only (service/secret key) RPCs for ayushflix-admin-panel
CREATE OR REPLACE FUNCTION public.admin_list_accounts()
RETURNS jsonb
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'userId', u.id::text,
    'email', COALESCE(u.email, ''),
    'createdAt', (extract(epoch from u.created_at) * 1000)::bigint
  ) ORDER BY u.created_at DESC), '[]'::jsonb)
  FROM auth.users u;
$$;

CREATE OR REPLACE FUNCTION public.admin_get_user_cloud(p_user_id uuid)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_owner uuid := public.effective_sync_owner(p_user_id);
  v_profiles jsonb;
  v_progress jsonb;
  v_watched jsonb;
BEGIN
  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'id', p.id, 'profile_index', p.profile_index, 'name', p.name, 'avatar_color_hex', p.avatar_color_hex
  ) ORDER BY p.profile_index), '[]'::jsonb)
  INTO v_profiles FROM public.profiles p WHERE p.user_id = v_owner;

  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'content_id', wp.content_id, 'content_type', wp.content_type, 'video_id', wp.video_id,
    'season', wp.season, 'episode', wp.episode, 'position', wp.position, 'duration', wp.duration,
    'last_watched', wp.last_watched, 'progress_key', wp.progress_key,
    'profileName', COALESCE(p.name, 'Profile ' || wp.profile_id::text)
  ) ORDER BY wp.last_watched DESC), '[]'::jsonb)
  INTO v_progress
  FROM public.watch_progress wp
  LEFT JOIN public.profiles p ON p.user_id = wp.user_id AND p.profile_index = wp.profile_id
  WHERE wp.user_id = v_owner AND NOT wp.deleted;

  SELECT COALESCE(jsonb_agg(jsonb_build_object(
    'content_id', wi.content_id, 'content_type', wi.content_type, 'title', wi.title,
    'season', wi.season, 'episode', wi.episode, 'watched_at', wi.watched_at,
    'profileName', COALESCE(p.name, 'Profile ' || wi.profile_id::text)
  ) ORDER BY wi.watched_at DESC), '[]'::jsonb)
  INTO v_watched
  FROM public.watched_items wi
  LEFT JOIN public.profiles p ON p.user_id = wi.user_id AND p.profile_index = wi.profile_id
  WHERE wi.user_id = v_owner AND NOT wi.deleted;

  RETURN jsonb_build_object('profiles', v_profiles, 'cloudProgress', v_progress, 'cloudWatched', v_watched);
END;
$$;

-- Restrict admin-only RPCs so anon/authenticated cannot invoke them directly
REVOKE ALL ON FUNCTION public.admin_list_accounts() FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_list_accounts() TO service_role;

REVOKE ALL ON FUNCTION public.admin_get_user_cloud(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_get_user_cloud(uuid) TO service_role;

REVOKE ALL ON FUNCTION public.get_admin_announcements() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_admin_announcements() TO anon, authenticated, service_role;

REVOKE ALL ON FUNCTION public.check_supporter_hashes(text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.check_supporter_hashes(text[]) TO anon, authenticated, service_role;

-- Explicit role grants so Publishable (anon/authenticated) and Secret (service_role) keys work cleanly
GRANT USAGE ON SCHEMA public TO anon, authenticated, service_role;
GRANT ALL ON TABLE public.admin_kv, public.admin_supporters, public.telemetry_sessions, public.telemetry_events, public.telemetry_errors TO service_role;
GRANT ALL ON TABLE public.user_sync_owners, public.sync_codes, public.linked_devices, public.profiles, public.profile_locks, public.addons, public.plugins, public.library_items, public.watch_progress, public.watched_items, public.profile_settings_blobs, public.home_catalog_settings, public.user_collections, public.media_servers, public.provider_credentials, public.calendar_series, public.tv_login_sessions, public.watch_parties, public.watch_party_members, public.watch_party_messages TO service_role;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO authenticated, service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.addons, public.plugins, public.profiles, public.linked_devices TO authenticated;
REVOKE ALL ON FUNCTION public.delete_my_account() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.delete_my_account() TO authenticated, service_role;
