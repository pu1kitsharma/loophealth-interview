import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { ITEM_STATUSES, itemsApi, type Item, type ItemStatus } from './api';

const PAGE_SIZE = 10;
const STATUS_LABEL: Record<ItemStatus, string> = { todo: 'To do', in_progress: 'In progress', done: 'Done' };

export default function App() {
  const qc = useQueryClient();
  const [q, setQ] = useState('');
  const [status, setStatus] = useState<ItemStatus | ''>('');
  const [offset, setOffset] = useState(0);

  const filters = { q: q.trim(), status, limit: PAGE_SIZE, offset };
  const list = useQuery({
    queryKey: ['items', filters],
    queryFn: () => itemsApi.list(filters),
    placeholderData: keepPreviousData, // no flicker while paging/filtering
  });

  // After any write, refetch every cached list instead of hand-patching the cache.
  const invalidate = () => qc.invalidateQueries({ queryKey: ['items'] });
  const create = useMutation({ mutationFn: itemsApi.create, onSuccess: invalidate });
  const update = useMutation({
    mutationFn: ({ id, data }: { id: string; data: Parameters<typeof itemsApi.update>[1] }) =>
      itemsApi.update(id, data),
    onSuccess: invalidate,
  });
  const remove = useMutation({ mutationFn: itemsApi.remove, onSuccess: invalidate });

  const mutationError = create.error ?? update.error ?? remove.error;
  const total = list.data?.total ?? 0;

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      <div className="mx-auto max-w-3xl p-6">
        <h1 className="mb-6 text-2xl font-semibold">Items</h1>

        <CreateForm onCreate={(data) => create.mutate(data)} pending={create.isPending} />

        {mutationError && (
          <p className="mb-4 rounded bg-red-50 p-3 text-sm text-red-700">{mutationError.message}</p>
        )}

        <div className="mb-3 flex gap-2">
          <input
            className="flex-1 rounded border border-slate-300 px-3 py-2"
            placeholder="Search…"
            value={q}
            onChange={(e) => {
              setQ(e.target.value);
              setOffset(0);
            }}
          />
          <select
            className="rounded border border-slate-300 px-3 py-2"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as ItemStatus | '');
              setOffset(0);
            }}
          >
            <option value="">All statuses</option>
            {ITEM_STATUSES.map((s) => (
              <option key={s} value={s}>
                {STATUS_LABEL[s]}
              </option>
            ))}
          </select>
        </div>

        {list.isPending && <p className="text-slate-500">Loading…</p>}
        {list.isError && <p className="text-red-600">Failed to load: {list.error.message}</p>}

        <ul className="divide-y divide-slate-200 rounded border border-slate-200 bg-white">
          {list.data?.data.map((item) => (
            <ItemRow
              key={item.id}
              item={item}
              onUpdate={(data) => update.mutate({ id: item.id, data })}
              onDelete={() => confirm(`Delete "${item.name}"?`) && remove.mutate(item.id)}
            />
          ))}
          {list.data && list.data.data.length === 0 && <li className="p-4 text-slate-500">No items.</li>}
        </ul>

        <div className="mt-3 flex items-center justify-between text-sm text-slate-600">
          <span>
            {total === 0 ? 0 : offset + 1}–{Math.min(offset + PAGE_SIZE, total)} of {total}
          </span>
          <div className="flex gap-2">
            <button
              className="rounded border px-3 py-1 disabled:opacity-40"
              disabled={offset === 0}
              onClick={() => setOffset(Math.max(0, offset - PAGE_SIZE))}
            >
              Prev
            </button>
            <button
              className="rounded border px-3 py-1 disabled:opacity-40"
              disabled={offset + PAGE_SIZE >= total}
              onClick={() => setOffset(offset + PAGE_SIZE)}
            >
              Next
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}

function CreateForm({
  onCreate,
  pending,
}: {
  onCreate: (data: { name: string; description?: string }) => void;
  pending: boolean;
}) {
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');

  function submit(e: FormEvent) {
    e.preventDefault();
    if (!name.trim()) return;
    onCreate({ name, description: description || undefined });
    setName('');
    setDescription('');
  }

  return (
    <form onSubmit={submit} className="mb-6 flex flex-col gap-2 rounded border border-slate-200 bg-white p-4">
      <input
        className="rounded border border-slate-300 px-3 py-2"
        placeholder="Name"
        value={name}
        onChange={(e) => setName(e.target.value)}
      />
      <input
        className="rounded border border-slate-300 px-3 py-2"
        placeholder="Description (optional)"
        value={description}
        onChange={(e) => setDescription(e.target.value)}
      />
      <button
        className="self-start rounded bg-slate-900 px-4 py-2 text-white disabled:opacity-50"
        disabled={pending || !name.trim()}
      >
        {pending ? 'Adding…' : 'Add item'}
      </button>
    </form>
  );
}

function ItemRow({
  item,
  onUpdate,
  onDelete,
}: {
  item: Item;
  onUpdate: (data: Partial<Pick<Item, 'name' | 'status'>>) => void;
  onDelete: () => void;
}) {
  const [editing, setEditing] = useState(false);
  const [name, setName] = useState(item.name);

  return (
    <li className="flex items-center gap-3 p-3">
      <div className="flex-1">
        {editing ? (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (name.trim() && name !== item.name) onUpdate({ name });
              setEditing(false);
            }}
          >
            <input
              autoFocus
              className="w-full rounded border border-slate-300 px-2 py-1"
              value={name}
              onChange={(e) => setName(e.target.value)}
              onBlur={() => setEditing(false)}
            />
          </form>
        ) : (
          <button className="text-left font-medium" onClick={() => (setName(item.name), setEditing(true))}>
            {item.name}
          </button>
        )}
        {item.description && <p className="text-sm text-slate-500">{item.description}</p>}
      </div>
      <select
        className="rounded border border-slate-300 px-2 py-1 text-sm"
        value={item.status}
        onChange={(e) => onUpdate({ status: e.target.value as ItemStatus })}
      >
        {ITEM_STATUSES.map((s) => (
          <option key={s} value={s}>
            {STATUS_LABEL[s]}
          </option>
        ))}
      </select>
      <button className="text-sm text-red-600 hover:underline" onClick={onDelete}>
        Delete
      </button>
    </li>
  );
}
