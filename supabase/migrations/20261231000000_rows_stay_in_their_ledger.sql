-- =============================================================================
-- Migration: a row stays in the ledger it was made in
--
-- The update policies check the old row for membership and the new row for write access. That lets
-- a member who may only view a ledger set `ledger_id` to a ledger of their own, which takes the row
-- out of the shared one. The app never does this, but a hand-written request can.
--
-- A trigger rather than a column privilege: the app's upserts list every column, `ledger_id`
-- included (with the value the row already has), so revoking update on it would refuse them all.
--
-- To move rows by hand in the SQL editor, disable the trigger for that transaction.
--
-- Safe to re-run.
-- =============================================================================

create or replace function public.refuse_ledger_change()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  raise exception 'A row can''t be moved to another ledger' using errcode = '42501';
end;
$$;

revoke all on function public.refuse_ledger_change() from public, anon, authenticated;

do $$
declare
  t text;
begin
  foreach t in array array['accounts', 'transactions', 'transaction_entries', 'assets', 'invoices', 'user_settings']
  loop
    continue when to_regclass('public.' || t) is null;
    execute format('drop trigger if exists %I on public.%I', 'trg_' || t || '_same_ledger', t);
    execute format(
      'create trigger %I before update on public.%I for each row when (new.ledger_id is distinct from old.ledger_id) execute function public.refuse_ledger_change()',
      'trg_' || t || '_same_ledger', t);
  end loop;
end;
$$;
