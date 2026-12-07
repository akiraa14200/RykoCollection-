create table if not exists public.comic_classifications (
    anilist_id integer primary key,
    title text not null default '',
    alternative_titles text[] not null default '{}',
    comic_type text not null default 'UNKNOWN'
        check (comic_type in ('MANGA', 'MANHWA', 'MANHUA', 'UNKNOWN')),
    confidence integer not null default 0
        check (confidence between 0 and 100),
    reason text not null default '',
    sources jsonb not null default '[]'::jsonb,
    verified boolean not null default false,
    manually_corrected boolean not null default false,
    last_checked timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

alter table public.comic_classifications enable row level security;

grant select on public.comic_classifications to anon, authenticated;
grant insert, update, delete on public.comic_classifications to authenticated;

drop policy if exists "Comic classifications are publicly readable" on public.comic_classifications;
create policy "Comic classifications are publicly readable"
    on public.comic_classifications
    for select to anon, authenticated
    using (true);

drop policy if exists "Admins can insert comic classifications" on public.comic_classifications;
create policy "Admins can insert comic classifications"
    on public.comic_classifications
    for insert to authenticated
    with check (
        auth.uid() = '4da14151-419b-4872-8e5b-6ec38185cdbf'::uuid
        or exists (
            select 1 from public.admin_users au
            where au.user_id = auth.uid()
        )
    );

drop policy if exists "Admins can update comic classifications" on public.comic_classifications;
create policy "Admins can update comic classifications"
    on public.comic_classifications
    for update to authenticated
    using (
        auth.uid() = '4da14151-419b-4872-8e5b-6ec38185cdbf'::uuid
        or exists (
            select 1 from public.admin_users au
            where au.user_id = auth.uid()
        )
    )
    with check (
        auth.uid() = '4da14151-419b-4872-8e5b-6ec38185cdbf'::uuid
        or exists (
            select 1 from public.admin_users au
            where au.user_id = auth.uid()
        )
    );

drop policy if exists "Admins can delete comic classifications" on public.comic_classifications;
create policy "Admins can delete comic classifications"
    on public.comic_classifications
    for delete to authenticated
    using (
        auth.uid() = '4da14151-419b-4872-8e5b-6ec38185cdbf'::uuid
        or exists (
            select 1 from public.admin_users au
            where au.user_id = auth.uid()
        )
    );
