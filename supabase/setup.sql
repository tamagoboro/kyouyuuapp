-- おうち伝言板（kyouyuuapp）用のテーブルと関数
-- Drawkerと同じSupabaseプロジェクトに入れるため、すべて kazoku_ で始まる名前にしています。
-- Drawkerのテーブルには一切触りません。何度実行しても大丈夫です。
--
-- 仕組み：テーブルはRLSで直接読めないようにし、アプリは下の関数（RPC）だけを通して読み書きします。
-- 関数は各メンバーの秘密トークンを確認してから、その家族のデータだけを返します。

create table if not exists public.kazoku_groups (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  invite_code text not null unique,
  channel text not null unique,
  created_at timestamptz not null default now()
);

create table if not exists public.kazoku_members (
  id uuid primary key default gen_random_uuid(),
  group_id uuid not null references public.kazoku_groups(id) on delete cascade,
  name text not null,
  token text not null unique,
  created_at timestamptz not null default now(),
  last_seen timestamptz
);
create index if not exists kazoku_members_group_idx on public.kazoku_members(group_id);

create table if not exists public.kazoku_messages (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.kazoku_groups(id) on delete cascade,
  member_id uuid references public.kazoku_members(id) on delete set null,
  kind text not null default 'text',
  body text not null,
  created_at timestamptz not null default now()
);
create index if not exists kazoku_messages_group_idx on public.kazoku_messages(group_id, id desc);

create table if not exists public.kazoku_acks (
  message_id bigint not null references public.kazoku_messages(id) on delete cascade,
  member_id uuid not null references public.kazoku_members(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (message_id, member_id)
);

alter table public.kazoku_groups   enable row level security;
alter table public.kazoku_members  enable row level security;
alter table public.kazoku_messages enable row level security;
alter table public.kazoku_acks     enable row level security;
revoke all on table public.kazoku_groups, public.kazoku_members, public.kazoku_messages, public.kazoku_acks from public;
do $$ begin
  execute 'revoke all on table public.kazoku_groups, public.kazoku_members, public.kazoku_messages, public.kazoku_acks from anon, authenticated';
exception when undefined_object then null; end $$;

-- ===== 内部用の関数（アプリからは呼べない） =====

create or replace function public.kazoku__code(n int) returns text
language plpgsql volatile set search_path = public as $$
declare
  alphabet text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  b bytea := substring(uuid_send(gen_random_uuid()) from 1 for 6)
          || substring(uuid_send(gen_random_uuid()) from 1 for 6);
  r text := '';
begin
  for i in 0..least(n, 12) - 1 loop
    r := r || substr(alphabet, (get_byte(b, i) % 32) + 1, 1);
  end loop;
  return r;
end $$;

create or replace function public.kazoku__token() returns text
language sql volatile set search_path = public as $$
  select encode(uuid_send(gen_random_uuid()) || uuid_send(gen_random_uuid()), 'hex')
$$;

create or replace function public.kazoku__me(p_token text) returns public.kazoku_members
language plpgsql stable security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  select * into m from public.kazoku_members where token = p_token;
  if not found then
    raise exception 'invalid_token' using errcode = 'P0001';
  end if;
  return m;
end $$;

-- 家族全員の端末に「更新があったよ」と知らせる（Supabase Realtime）
create or replace function public.kazoku__ping(p_group uuid) returns void
language plpgsql security definer set search_path = public as $$
declare ch text;
begin
  select channel into ch from public.kazoku_groups where id = p_group;
  begin
    perform realtime.send(jsonb_build_object('at', now()), 'changed', ch, false);
  exception when others then
    null; -- Realtimeが使えなくても書き込み自体は成功させる
  end;
end $$;

create or replace function public.kazoku__session(m public.kazoku_members) returns json
language sql stable security definer set search_path = public as $$
  select json_build_object(
    'token', m.token,
    'member_id', m.id,
    'name', m.name,
    'group_name', g.name,
    'channel', g.channel)
  from public.kazoku_groups g where g.id = m.group_id
$$;

-- ===== アプリから呼ぶ関数 =====

-- 家族グループを新しく作る
create or replace function public.kazoku_create_group(p_group_name text, p_member_name text) returns json
language plpgsql volatile security definer set search_path = public as $$
declare g public.kazoku_groups; m public.kazoku_members; code text;
begin
  if coalesce(btrim(p_member_name), '') = '' then raise exception 'name_required' using errcode = 'P0001'; end if;
  loop
    code := public.kazoku__code(8);
    exit when not exists (select 1 from public.kazoku_groups where invite_code = code);
  end loop;
  insert into public.kazoku_groups(name, invite_code, channel)
  values (left(coalesce(nullif(btrim(p_group_name), ''), 'わが家'), 30), code, 'kazoku-' || public.kazoku__token())
  returning * into g;
  insert into public.kazoku_members(group_id, name, token, last_seen)
  values (g.id, left(btrim(p_member_name), 20), public.kazoku__token(), now())
  returning * into m;
  return public.kazoku__session(m);
end $$;

-- 招待コードで家族に参加する
create or replace function public.kazoku_join(p_code text, p_member_name text) returns json
language plpgsql volatile security definer set search_path = public as $$
declare g public.kazoku_groups; m public.kazoku_members;
begin
  if coalesce(btrim(p_member_name), '') = '' then raise exception 'name_required' using errcode = 'P0001'; end if;
  select * into g from public.kazoku_groups
   where invite_code = upper(regexp_replace(coalesce(p_code, ''), '[^A-Za-z0-9]', '', 'g'));
  if not found then
    perform pg_sleep(1); -- 総当たり対策
    raise exception 'invalid_code' using errcode = 'P0001';
  end if;
  insert into public.kazoku_members(group_id, name, token, last_seen)
  values (g.id, left(btrim(p_member_name), 20), public.kazoku__token(), now())
  returning * into m;
  perform public.kazoku__ping(g.id);
  return public.kazoku__session(m);
end $$;

-- 最新の伝言と家族の一覧
create or replace function public.kazoku_feed(p_token text, p_limit int default 50) returns json
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; result json;
begin
  m := public.kazoku__me(p_token);
  update public.kazoku_members set last_seen = now() where id = m.id;
  select json_build_object(
    'group', json_build_object('name', g.name, 'invite_code', g.invite_code, 'channel', g.channel),
    'me', m.id,
    'members', (
      select coalesce(json_agg(json_build_object('id', x.id, 'name', x.name) order by x.created_at), '[]'::json)
      from public.kazoku_members x where x.group_id = g.id),
    'messages', (
      select coalesce(json_agg(t order by t.id desc), '[]'::json) from (
        select msg.id, msg.member_id, msg.kind, msg.body,
               (extract(epoch from msg.created_at) * 1000)::bigint as at,
               (select coalesce(json_agg(a.member_id order by a.created_at), '[]'::json)
                  from public.kazoku_acks a where a.message_id = msg.id) as acks
        from public.kazoku_messages msg
        where msg.group_id = g.id
        order by msg.id desc
        limit greatest(1, least(coalesce(p_limit, 50), 200))
      ) t)
  ) into result
  from public.kazoku_groups g where g.id = m.group_id;
  return result;
end $$;

-- 伝言を送る（kind: text / home / meal / nomeal / late / buy）
create or replace function public.kazoku_post(p_token text, p_kind text, p_body text) returns bigint
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; new_id bigint; k text := coalesce(p_kind, 'text');
begin
  m := public.kazoku__me(p_token);
  if k not in ('text', 'home', 'meal', 'nomeal', 'late', 'buy') then k := 'text'; end if;
  if coalesce(btrim(p_body), '') = '' then raise exception 'body_required' using errcode = 'P0001'; end if;
  insert into public.kazoku_messages(group_id, member_id, kind, body)
  values (m.group_id, m.id, k, left(btrim(p_body), 500))
  returning id into new_id;
  -- 古い伝言は家族ごとに最新500件まで残す
  delete from public.kazoku_messages
   where group_id = m.group_id
     and id < (select id from public.kazoku_messages where group_id = m.group_id order by id desc offset 499 limit 1);
  perform public.kazoku__ping(m.group_id);
  return new_id;
end $$;

-- 「了解」を付ける／外す。戻り値は付いた状態ならtrue
create or replace function public.kazoku_ack(p_token text, p_message_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; now_acked boolean;
begin
  m := public.kazoku__me(p_token);
  if not exists (select 1 from public.kazoku_messages where id = p_message_id and group_id = m.group_id) then
    raise exception 'not_found' using errcode = 'P0001';
  end if;
  if exists (select 1 from public.kazoku_acks where message_id = p_message_id and member_id = m.id) then
    delete from public.kazoku_acks where message_id = p_message_id and member_id = m.id;
    now_acked := false;
  else
    insert into public.kazoku_acks(message_id, member_id) values (p_message_id, m.id);
    now_acked := true;
  end if;
  perform public.kazoku__ping(m.group_id);
  return now_acked;
end $$;

-- 自分の伝言を消す
create or replace function public.kazoku_delete_message(p_token text, p_message_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; n int;
begin
  m := public.kazoku__me(p_token);
  delete from public.kazoku_messages where id = p_message_id and member_id = m.id;
  get diagnostics n = row_count;
  if n > 0 then perform public.kazoku__ping(m.group_id); end if;
  return n > 0;
end $$;

-- 名前を変える
create or replace function public.kazoku_rename(p_token text, p_name text) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  if coalesce(btrim(p_name), '') = '' then raise exception 'name_required' using errcode = 'P0001'; end if;
  update public.kazoku_members set name = left(btrim(p_name), 20) where id = m.id;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

-- 家族グループから抜ける（最後の1人が抜けたらグループごと消える）
create or replace function public.kazoku_leave(p_token text) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  delete from public.kazoku_members where id = m.id;
  if not exists (select 1 from public.kazoku_members where group_id = m.group_id) then
    delete from public.kazoku_groups where id = m.group_id;
  else
    perform public.kazoku__ping(m.group_id);
  end if;
  return true;
end $$;

-- ===== 権限 =====
revoke all on function public.kazoku__code(int), public.kazoku__token(), public.kazoku__me(text),
  public.kazoku__ping(uuid), public.kazoku__session(public.kazoku_members),
  public.kazoku_create_group(text, text), public.kazoku_join(text, text), public.kazoku_feed(text, int),
  public.kazoku_post(text, text, text), public.kazoku_ack(text, bigint), public.kazoku_delete_message(text, bigint),
  public.kazoku_rename(text, text), public.kazoku_leave(text)
  from public;
do $$ begin
  execute 'revoke all on function public.kazoku__code(int), public.kazoku__token(), public.kazoku__me(text),
    public.kazoku__ping(uuid), public.kazoku__session(public.kazoku_members) from anon, authenticated';
  execute 'grant execute on function public.kazoku_create_group(text, text), public.kazoku_join(text, text),
    public.kazoku_feed(text, int), public.kazoku_post(text, text, text), public.kazoku_ack(text, bigint),
    public.kazoku_delete_message(text, bigint), public.kazoku_rename(text, text), public.kazoku_leave(text)
    to anon, authenticated';
exception when undefined_object then null; end $$;

select 'おうち伝言板の準備ができました' as result;
-- おうち伝言板 v2 の追加分
-- schema.sql を実行したあとに、これを1回実行してください。何度実行しても大丈夫です。
-- 今までの伝言や家族のデータはそのまま残ります。Drawkerのテーブルには触りません。

-- ===== 列の追加 =====
alter table public.kazoku_groups   add column if not exists presets jsonb;
alter table public.kazoku_members  add column if not exists status text;
alter table public.kazoku_members  add column if not exists status_at timestamptz;
alter table public.kazoku_messages add column if not exists emoji text;
alter table public.kazoku_messages add column if not exists options jsonb;
alter table public.kazoku_messages add column if not exists pinned boolean not null default false;
alter table public.kazoku_messages add column if not exists nudged_at timestamptz;
alter table public.kazoku_acks     add column if not exists reaction text not null default '👍';

-- ===== 新しいテーブル =====
create table if not exists public.kazoku_photos (
  message_id bigint primary key references public.kazoku_messages(id) on delete cascade,
  data bytea not null,
  created_at timestamptz not null default now()
);

create table if not exists public.kazoku_votes (
  message_id bigint not null references public.kazoku_messages(id) on delete cascade,
  member_id uuid not null references public.kazoku_members(id) on delete cascade,
  idx int not null,
  primary key (message_id, member_id)
);

create table if not exists public.kazoku_items (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.kazoku_groups(id) on delete cascade,
  name text not null,
  added_by uuid references public.kazoku_members(id) on delete set null,
  done_by uuid references public.kazoku_members(id) on delete set null,
  done_at timestamptz,
  created_at timestamptz not null default now()
);
create index if not exists kazoku_items_group_idx on public.kazoku_items(group_id);

create table if not exists public.kazoku_meals (
  group_id uuid not null references public.kazoku_groups(id) on delete cascade,
  member_id uuid not null references public.kazoku_members(id) on delete cascade,
  day date not null,
  status text not null,
  updated_at timestamptz not null default now(),
  primary key (member_id, day)
);
create index if not exists kazoku_meals_group_idx on public.kazoku_meals(group_id, day);

create table if not exists public.kazoku_events (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.kazoku_groups(id) on delete cascade,
  day date not null,
  time text,
  title text not null,
  yearly boolean not null default false,
  created_by uuid references public.kazoku_members(id) on delete set null,
  created_at timestamptz not null default now()
);
create index if not exists kazoku_events_group_idx on public.kazoku_events(group_id, day);

create table if not exists public.kazoku_routines (
  id bigint generated always as identity primary key,
  group_id uuid not null references public.kazoku_groups(id) on delete cascade,
  hhmm text not null,
  days int not null default 127,
  kind text not null default 'text',
  body text not null,
  created_by uuid references public.kazoku_members(id) on delete set null,
  created_at timestamptz not null default now()
);

do $$
declare t text;
begin
  foreach t in array array['kazoku_photos','kazoku_votes','kazoku_items','kazoku_meals','kazoku_events','kazoku_routines'] loop
    execute format('alter table public.%I enable row level security', t);
    execute format('revoke all on table public.%I from public', t);
    begin
      execute format('revoke all on table public.%I from anon, authenticated', t);
    exception when undefined_object then null; end;
  end loop;
end $$;

-- ===== 内部用 =====
create or replace function public.kazoku__today() returns date
language sql stable as $$ select (now() at time zone 'Asia/Tokyo')::date $$;

create or replace function public.kazoku__default_presets() returns jsonb
language sql immutable as $$
  select '[{"kind":"home","emoji":"🏠","label":"今から帰る"},
           {"kind":"meal","emoji":"🍚","label":"ご飯いる"},
           {"kind":"nomeal","emoji":"🙅","label":"ご飯いらない"},
           {"kind":"late","emoji":"🌙","label":"遅くなる"}]'::jsonb
$$;

create or replace function public.kazoku__ms(t timestamptz) returns bigint
language sql immutable as $$ select (extract(epoch from t) * 1000)::bigint $$;

-- ===== 一覧（全部入り） =====
create or replace function public.kazoku_feed(p_token text, p_limit int default 50) returns json
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; result json; today date := public.kazoku__today();
begin
  m := public.kazoku__me(p_token);
  update public.kazoku_members set last_seen = now() where id = m.id;
  select json_build_object(
    'version', 2,
    'today', today,
    'group', json_build_object('name', g.name, 'invite_code', g.invite_code, 'channel', g.channel,
                               'presets', coalesce(g.presets, public.kazoku__default_presets())),
    'me', m.id,
    'members', (
      select coalesce(json_agg(json_build_object('id', x.id, 'name', x.name, 'status', x.status,
               'status_at', public.kazoku__ms(x.status_at)) order by x.created_at), '[]'::json)
      from public.kazoku_members x where x.group_id = g.id),
    'messages', (
      select coalesce(json_agg(t order by t.pinned desc, t.id desc), '[]'::json) from (
        select msg.id, msg.member_id, msg.kind, msg.body, msg.emoji, msg.options, msg.pinned,
               public.kazoku__ms(msg.created_at) as at,
               public.kazoku__ms(msg.nudged_at) as nudged_at,
               exists (select 1 from public.kazoku_photos p where p.message_id = msg.id) as has_photo,
               (select coalesce(json_agg(a.member_id order by a.created_at), '[]'::json)
                  from public.kazoku_acks a where a.message_id = msg.id) as acks,
               (select coalesce(json_agg(json_build_object('m', a.member_id, 'r', a.reaction) order by a.created_at), '[]'::json)
                  from public.kazoku_acks a where a.message_id = msg.id) as reactions,
               (select coalesce(json_agg(json_build_object('m', v.member_id, 'i', v.idx)), '[]'::json)
                  from public.kazoku_votes v where v.message_id = msg.id) as votes
        from public.kazoku_messages msg
        where msg.group_id = g.id
          and (msg.pinned or msg.id in (
            select id from public.kazoku_messages where group_id = g.id
            order by id desc limit greatest(1, least(coalesce(p_limit, 50), 200))))
      ) t),
    'items', (
      select coalesce(json_agg(json_build_object('id', i.id, 'name', i.name, 'added_by', i.added_by,
               'done_by', i.done_by, 'done_at', public.kazoku__ms(i.done_at)) order by (i.done_at is not null), i.id), '[]'::json)
      from public.kazoku_items i
      where i.group_id = g.id and (i.done_at is null or i.done_at > now() - interval '1 day')),
    'meals', (
      select coalesce(json_agg(json_build_object('m', ml.member_id, 's', ml.status)), '[]'::json)
      from public.kazoku_meals ml where ml.group_id = g.id and ml.day = today),
    'events', (
      select coalesce(json_agg(json_build_object('id', e.id, 'day', e.day, 'time', e.time, 'title', e.title,
               'yearly', e.yearly, 'by', e.created_by) order by e.day, e.time nulls first), '[]'::json)
      from public.kazoku_events e
      where e.group_id = g.id and (e.yearly or e.day >= today - 1)),
    'routines', (
      select coalesce(json_agg(json_build_object('id', r.id, 'hhmm', r.hhmm, 'days', r.days, 'kind', r.kind,
               'body', r.body) order by r.hhmm), '[]'::json)
      from public.kazoku_routines r where r.group_id = g.id)
  ) into result
  from public.kazoku_groups g where g.id = m.group_id;
  return result;
end $$;

-- ===== 伝言を送る（全部入り） =====
create or replace function public.kazoku_send(p_token text, p_kind text, p_body text,
  p_emoji text default null, p_options jsonb default null, p_photo text default null) returns bigint
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; new_id bigint; k text := coalesce(p_kind, 'text'); opts jsonb := null;
begin
  m := public.kazoku__me(p_token);
  if k not in ('text', 'home', 'meal', 'nomeal', 'late', 'buy', 'shop', 'photo', 'poll', 'sos') then k := 'text'; end if;
  if coalesce(btrim(p_body), '') = '' then raise exception 'body_required' using errcode = 'P0001'; end if;
  if k = 'poll' then
    select jsonb_agg(left(btrim(x), 40)) into opts
      from jsonb_array_elements_text(coalesce(p_options, '[]'::jsonb)) as x
     where btrim(x) <> '';
    if opts is null or jsonb_array_length(opts) < 2 then raise exception 'options_required' using errcode = 'P0001'; end if;
    if jsonb_array_length(opts) > 8 then raise exception 'too_many_options' using errcode = 'P0001'; end if;
  end if;
  if k = 'photo' and coalesce(p_photo, '') = '' then raise exception 'photo_required' using errcode = 'P0001'; end if;
  if p_photo is not null and length(p_photo) > 1500000 then raise exception 'photo_too_big' using errcode = 'P0001'; end if;

  insert into public.kazoku_messages(group_id, member_id, kind, body, emoji, options)
  values (m.group_id, m.id, k, left(btrim(p_body), 500), left(nullif(btrim(coalesce(p_emoji, '')), ''), 8), opts)
  returning id into new_id;

  if p_photo is not null and p_photo <> '' then
    insert into public.kazoku_photos(message_id, data) values (new_id, decode(p_photo, 'base64'));
  end if;

  -- ボタンに合わせて、ご飯表と今どこを自動で変える
  if k in ('meal', 'nomeal') then
    insert into public.kazoku_meals(group_id, member_id, day, status, updated_at)
    values (m.group_id, m.id, public.kazoku__today(), case k when 'meal' then 'yes' else 'no' end, now())
    on conflict (member_id, day) do update set status = excluded.status, updated_at = now();
  elsif k = 'home' then
    update public.kazoku_members set status = '🚃帰宅中', status_at = now() where id = m.id;
  end if;

  -- 古い伝言は最新500件まで、写真は14日で消す（ピン留めは残す）
  delete from public.kazoku_messages
   where group_id = m.group_id and not pinned
     and id < (select id from public.kazoku_messages where group_id = m.group_id order by id desc offset 499 limit 1);
  delete from public.kazoku_photos p using public.kazoku_messages msg
   where p.message_id = msg.id and msg.group_id = m.group_id and p.created_at < now() - interval '14 days';
  delete from public.kazoku_events where group_id = m.group_id and not yearly and day < public.kazoku__today() - 7;

  perform public.kazoku__ping(m.group_id);
  return new_id;
end $$;

-- 旧版アプリ用
create or replace function public.kazoku_post(p_token text, p_kind text, p_body text) returns bigint
language sql volatile security definer set search_path = public as $$
  select public.kazoku_send(p_token, p_kind, p_body, null, null, null)
$$;

create or replace function public.kazoku_photo(p_token text, p_message_id bigint) returns text
language plpgsql stable security definer set search_path = public as $$
declare m public.kazoku_members; d bytea;
begin
  m := public.kazoku__me(p_token);
  select p.data into d from public.kazoku_photos p join public.kazoku_messages msg on msg.id = p.message_id
   where p.message_id = p_message_id and msg.group_id = m.group_id;
  if d is null then return null; end if;
  return translate(encode(d, 'base64'), E'\n', '');
end $$;

-- ===== 返事・投票・ピン・再通知 =====
create or replace function public.kazoku_react(p_token text, p_message_id bigint, p_reaction text) returns text
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; cur text; r text := left(coalesce(nullif(btrim(p_reaction), ''), '👍'), 8);
begin
  m := public.kazoku__me(p_token);
  if not exists (select 1 from public.kazoku_messages where id = p_message_id and group_id = m.group_id) then
    raise exception 'not_found' using errcode = 'P0001';
  end if;
  select reaction into cur from public.kazoku_acks where message_id = p_message_id and member_id = m.id;
  if cur = r then
    delete from public.kazoku_acks where message_id = p_message_id and member_id = m.id;
    r := null;
  else
    insert into public.kazoku_acks(message_id, member_id, reaction) values (p_message_id, m.id, r)
    on conflict (message_id, member_id) do update set reaction = excluded.reaction, created_at = now();
  end if;
  perform public.kazoku__ping(m.group_id);
  return r;
end $$;

create or replace function public.kazoku_ack(p_token text, p_message_id bigint) returns boolean
language sql volatile security definer set search_path = public as $$
  select public.kazoku_react(p_token, p_message_id, '👍') is not null
$$;

create or replace function public.kazoku_vote(p_token text, p_message_id bigint, p_idx int) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; opts jsonb; cur int;
begin
  m := public.kazoku__me(p_token);
  select options into opts from public.kazoku_messages where id = p_message_id and group_id = m.group_id and kind = 'poll';
  if opts is null then raise exception 'not_found' using errcode = 'P0001'; end if;
  if p_idx < 0 or p_idx >= jsonb_array_length(opts) then raise exception 'bad_option' using errcode = 'P0001'; end if;
  select idx into cur from public.kazoku_votes where message_id = p_message_id and member_id = m.id;
  if cur = p_idx then
    delete from public.kazoku_votes where message_id = p_message_id and member_id = m.id;
  else
    insert into public.kazoku_votes(message_id, member_id, idx) values (p_message_id, m.id, p_idx)
    on conflict (message_id, member_id) do update set idx = excluded.idx;
  end if;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

create or replace function public.kazoku_pin(p_token text, p_message_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; v boolean;
begin
  m := public.kazoku__me(p_token);
  update public.kazoku_messages set pinned = not pinned
   where id = p_message_id and group_id = m.group_id returning pinned into v;
  if v is null then raise exception 'not_found' using errcode = 'P0001'; end if;
  perform public.kazoku__ping(m.group_id);
  return v;
end $$;

create or replace function public.kazoku_nudge(p_token text, p_message_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; n int;
begin
  m := public.kazoku__me(p_token);
  update public.kazoku_messages set nudged_at = now()
   where id = p_message_id and group_id = m.group_id and member_id = m.id
     and (nudged_at is null or nudged_at < now() - interval '1 minute');
  get diagnostics n = row_count;
  if n > 0 then perform public.kazoku__ping(m.group_id); end if;
  return n > 0;
end $$;

-- ===== 今どこ・ご飯表 =====
create or replace function public.kazoku_set_status(p_token text, p_status text) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  update public.kazoku_members set status = left(nullif(btrim(coalesce(p_status, '')), ''), 12), status_at = now()
   where id = m.id;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

create or replace function public.kazoku_set_meal(p_token text, p_status text) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  if p_status is null or p_status = '' then
    delete from public.kazoku_meals where member_id = m.id and day = public.kazoku__today();
  elsif p_status in ('yes', 'no', 'late') then
    insert into public.kazoku_meals(group_id, member_id, day, status, updated_at)
    values (m.group_id, m.id, public.kazoku__today(), p_status, now())
    on conflict (member_id, day) do update set status = excluded.status, updated_at = now();
  else
    raise exception 'bad_status' using errcode = 'P0001';
  end if;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

-- ===== 買い物リスト =====
create or replace function public.kazoku_item_add(p_token text, p_name text) returns bigint
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; new_id bigint;
begin
  m := public.kazoku__me(p_token);
  if coalesce(btrim(p_name), '') = '' then raise exception 'name_required' using errcode = 'P0001'; end if;
  if (select count(*) from public.kazoku_items where group_id = m.group_id and done_at is null) >= 100 then
    raise exception 'too_many_items' using errcode = 'P0001';
  end if;
  insert into public.kazoku_items(group_id, name, added_by) values (m.group_id, left(btrim(p_name), 40), m.id)
  returning id into new_id;
  delete from public.kazoku_items where group_id = m.group_id and done_at < now() - interval '1 day';
  perform public.kazoku__ping(m.group_id);
  return new_id;
end $$;

create or replace function public.kazoku_item_toggle(p_token text, p_item_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; done boolean;
begin
  m := public.kazoku__me(p_token);
  update public.kazoku_items
     set done_at = case when done_at is null then now() else null end,
         done_by = case when done_at is null then m.id else null end
   where id = p_item_id and group_id = m.group_id
  returning done_at is not null into done;
  if done is null then raise exception 'not_found' using errcode = 'P0001'; end if;
  perform public.kazoku__ping(m.group_id);
  return done;
end $$;

create or replace function public.kazoku_item_delete(p_token text, p_item_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  delete from public.kazoku_items where id = p_item_id and group_id = m.group_id;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

create or replace function public.kazoku_items_clear_done(p_token text) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  delete from public.kazoku_items where group_id = m.group_id and done_at is not null;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

-- ===== 家族カレンダー =====
create or replace function public.kazoku_event_add(p_token text, p_day date, p_time text, p_title text, p_yearly boolean)
returns bigint
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; new_id bigint;
begin
  m := public.kazoku__me(p_token);
  if coalesce(btrim(p_title), '') = '' then raise exception 'title_required' using errcode = 'P0001'; end if;
  if p_day is null then raise exception 'day_required' using errcode = 'P0001'; end if;
  insert into public.kazoku_events(group_id, day, time, title, yearly, created_by)
  values (m.group_id, p_day, left(nullif(btrim(coalesce(p_time, '')), ''), 5), left(btrim(p_title), 60),
          coalesce(p_yearly, false), m.id)
  returning id into new_id;
  perform public.kazoku__ping(m.group_id);
  return new_id;
end $$;

create or replace function public.kazoku_event_delete(p_token text, p_event_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  delete from public.kazoku_events where id = p_event_id and group_id = m.group_id;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

-- ===== 毎日のくり返し =====
create or replace function public.kazoku_routine_add(p_token text, p_hhmm text, p_days int, p_kind text, p_body text)
returns bigint
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; new_id bigint;
begin
  m := public.kazoku__me(p_token);
  if coalesce(p_hhmm, '') !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' then raise exception 'bad_time' using errcode = 'P0001'; end if;
  if coalesce(btrim(p_body), '') = '' then raise exception 'body_required' using errcode = 'P0001'; end if;
  if (select count(*) from public.kazoku_routines where group_id = m.group_id) >= 20 then
    raise exception 'too_many_routines' using errcode = 'P0001';
  end if;
  insert into public.kazoku_routines(group_id, hhmm, days, kind, body, created_by)
  values (m.group_id, p_hhmm, greatest(1, least(coalesce(p_days, 127), 127)),
          case when p_kind = 'meal_ask' then 'meal_ask' else 'text' end, left(btrim(p_body), 100), m.id)
  returning id into new_id;
  perform public.kazoku__ping(m.group_id);
  return new_id;
end $$;

create or replace function public.kazoku_routine_delete(p_token text, p_routine_id bigint) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members;
begin
  m := public.kazoku__me(p_token);
  delete from public.kazoku_routines where id = p_routine_id and group_id = m.group_id;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

-- ===== 定型ボタンの編集（家族みんなで共通） =====
create or replace function public.kazoku_set_presets(p_token text, p_presets jsonb) returns boolean
language plpgsql volatile security definer set search_path = public as $$
declare m public.kazoku_members; cleaned jsonb;
begin
  m := public.kazoku__me(p_token);
  if p_presets is null or jsonb_typeof(p_presets) <> 'array' then
    update public.kazoku_groups set presets = null where id = m.group_id; -- 初期に戻す
  else
    select coalesce(jsonb_agg(jsonb_build_object(
             'kind', case when x->>'kind' in ('home','meal','nomeal','late','buy','shop') then x->>'kind' else 'text' end,
             'emoji', left(coalesce(x->>'emoji', '💬'), 8),
             'label', left(btrim(x->>'label'), 20))), '[]'::jsonb)
      into cleaned
      from (select value as x from jsonb_array_elements(p_presets) limit 12) s
     where coalesce(btrim(x->>'label'), '') <> '';
    update public.kazoku_groups set presets = cleaned where id = m.group_id;
  end if;
  perform public.kazoku__ping(m.group_id);
  return true;
end $$;

-- ===== 権限 =====
do $$
declare f text;
begin
  foreach f in array array[
    'public.kazoku__today()', 'public.kazoku__default_presets()', 'public.kazoku__ms(timestamptz)'] loop
    execute 'revoke all on function ' || f || ' from public';
    begin execute 'revoke all on function ' || f || ' from anon, authenticated';
    exception when undefined_object then null; end;
  end loop;
  foreach f in array array[
    'public.kazoku_feed(text, int)', 'public.kazoku_send(text, text, text, text, jsonb, text)',
    'public.kazoku_post(text, text, text)', 'public.kazoku_photo(text, bigint)',
    'public.kazoku_react(text, bigint, text)', 'public.kazoku_ack(text, bigint)',
    'public.kazoku_vote(text, bigint, int)', 'public.kazoku_pin(text, bigint)', 'public.kazoku_nudge(text, bigint)',
    'public.kazoku_set_status(text, text)', 'public.kazoku_set_meal(text, text)',
    'public.kazoku_item_add(text, text)', 'public.kazoku_item_toggle(text, bigint)',
    'public.kazoku_item_delete(text, bigint)', 'public.kazoku_items_clear_done(text)',
    'public.kazoku_event_add(text, date, text, text, boolean)', 'public.kazoku_event_delete(text, bigint)',
    'public.kazoku_routine_add(text, text, int, text, text)', 'public.kazoku_routine_delete(text, bigint)',
    'public.kazoku_set_presets(text, jsonb)'] loop
    execute 'revoke all on function ' || f || ' from public';
    begin execute 'grant execute on function ' || f || ' to anon, authenticated';
    exception when undefined_object then null; end;
  end loop;
end $$;

select 'おうち伝言板 v2 の準備ができました' as result;
