export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
    public details?: unknown,
  ) {
    super(message);
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(`/api${path}`, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...init?.headers },
  });
  if (res.status === 204) return undefined as T;
  const body = await res.json().catch(() => null);
  if (!res.ok) throw new ApiError(res.status, body?.error ?? res.statusText, body?.details);
  return body as T;
}

export const http = {
  get: <T>(path: string) => request<T>(path),
  post: <T>(path: string, data: unknown) => request<T>(path, { method: 'POST', body: JSON.stringify(data) }),
  patch: <T>(path: string, data: unknown) => request<T>(path, { method: 'PATCH', body: JSON.stringify(data) }),
  delete: (path: string) => request<void>(path, { method: 'DELETE' }),
};

export interface Page<T> {
  data: T[];
  total: number;
  limit: number;
  offset: number;
}

// ---- items (example resource; mirror of server/src/modules/items) ----

export const ITEM_STATUSES = ['todo', 'in_progress', 'done'] as const;
export type ItemStatus = (typeof ITEM_STATUSES)[number];

export interface Item {
  id: string;
  name: string;
  description: string | null;
  status: ItemStatus;
  created_at: string;
  updated_at: string;
}

export interface ItemFilters {
  q?: string;
  status?: ItemStatus | '';
  limit?: number;
  offset?: number;
}

function toQuery(params: object): string {
  const entries = Object.entries(params).filter(([, v]) => v !== undefined && v !== '');
  return entries.length ? `?${new URLSearchParams(entries.map(([k, v]) => [k, String(v)]))}` : '';
}

export const itemsApi = {
  list: (filters: ItemFilters) => http.get<Page<Item>>(`/items${toQuery(filters)}`),
  get: (id: string) => http.get<Item>(`/items/${id}`),
  create: (data: Pick<Item, 'name'> & Partial<Pick<Item, 'description' | 'status'>>) => http.post<Item>('/items', data),
  update: (id: string, data: Partial<Pick<Item, 'name' | 'description' | 'status'>>) =>
    http.patch<Item>(`/items/${id}`, data),
  remove: (id: string) => http.delete(`/items/${id}`),
};
