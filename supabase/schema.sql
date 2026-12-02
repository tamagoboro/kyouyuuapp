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
