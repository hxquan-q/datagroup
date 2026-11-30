# Frontend Coding Conventions

## Directory Structure

```
src/
├── pages/                  # File-based routing (unplugin-vue-router)
│   └── <feature>/[id]/     # Dynamic route params: [id].vue
├── components/<feature>/   # Auto-imported, grouped by domain (see Component Layers)
├── api/
│   ├── http.ts             # Axios instance, interceptors, typed wrappers (get/post/put/del)
│   ├── types.ts            # Shared: IdResponse, PageResponse, BaseResourceVO, User
│   ├── openapi.types.ts    # Generated from docs/api/openapi.json; never edit manually
│   ├── query-keys.ts       # Shared Vue Query key factories
│   └── <feature>.ts        # Domain APIs + local VO/Request types
├── composables/            # Reusable composables, imported from their own file (no barrel)
├── stores/                 # Pinia (setup syntax)
├── locales/                # i18n (zh.ts, en.ts)
├── styles/                 # TailwindCSS 4 + Element Plus SCSS overrides
├── utils/                  # Pure utility functions (clipboard, codemirror, formatters)
└── plugins/                # i18n and Vue Query setup
```

**Path alias**: `~/` → `src/`. All imports use `~/api/...`, `~/components/...`, `~/stores/...`, `~/utils/...`.

**Vite proxy**: `/api` → `http://localhost:8085` (strips `/api` prefix).

**Auto-imports**: `vue`/`vue-router` APIs and `src/components/` (except `ui/` and `ai-elements/`) are auto-imported. Element Plus components auto-imported with sass on-demand.

## Component Layers

| Layer | Location | Responsibility |
|---|---|---|
| Vendored | `components/ui/`, `components/ai-elements/` | shadcn-vue and AI Elements sources, used only for the AI chat UI. Update them through the CLI (`components.json`); do not hand-edit. Not auto-registered: import explicitly. |
| Common | `components/common/`, `components/layouts/` | Cross-feature shells and widgets built on Element Plus (`DataTableShell`, `DetailPageShell`, `SegmentedTabs`, `AuthDialog`, charts, editors) and the app layout. |
| Feature | `components/<feature>/` | Business components for one domain (`datasource`, `mcp-service`, `subject`, `assistant`). |
| Page | `pages/` | Route params, data fetching, and page layout. Compose feature and common components. |

Rules:

- Pages and business components use Element Plus or `components/common/` for controls. Importing `components/ui/` is an ESLint error (`no-restricted-imports`); chat views import `components/ai-elements/` explicitly.
- The shared console palette and Element Plus `--ep-*` aliases are defined in `styles/tokens.css`. shadcn theme tokens in `styles/tailwind.css` consume those aliases so `ui/` and `ai-elements/` follow the same light and dark palette.

## Code Organization

- **Composables**: import each composable from its own file, e.g. `import { formatDateTime } from "~/composables/datetime"`. There is no `~/composables` barrel; importing it is an ESLint error (`no-restricted-imports`). A barrel would put every composable and its dependencies into the import graph of any module that needs one of them, e.g. the startup `BaseHeader` loading table APIs through `useTablePicker`.
- **Tests**: Vitest unit tests live in a `__tests__/` directory next to the source they cover, are named `*.test.ts`, and import the source through `../`. `pnpm test` runs them.
- **Component size**: once a component grows past about 500 lines, split it into feature subcomponents or composables the next time that feature changes. There is no `max-lines` lint rule, and existing large components are not split in standalone refactors.

## Lint and Format

- `pnpm lint` runs ESLint (Vue recommended + TypeScript recommended). `pnpm lint:fix` applies autofixes.
- `pnpm format` / `pnpm format:check` run Prettier: double quotes, semicolons, `printWidth` 100.
- Vendored components and generated files (`*.d.ts`, `openapi.types.ts`, `.eslintrc-auto-import.json`) are excluded from both.
- CI runs `lint` and `format:check` before tests and build.

## API Layer

All HTTP calls use the typed wrappers from `api/http.ts`:

```ts
import { get, post, put, del } from './http'
// get<T>(url, params?, signal?) → Promise<T>
// post<T, B>(url, body?, signal?) → Promise<T>
// put<T, B>(url, body?, signal?) → Promise<T>
// del<T>(url, params?, signal?) → Promise<T>
```

**Key behaviors**:
- Response interceptor returns `resp.data` directly
- `Authorization: Bearer <token>` injected from localStorage
- `Accept-Language` follows the active console locale (`zh` → `zh-CN`, otherwise `en`)
- 401 on login/register/guest requests is surfaced by the page; any other 401 shows a session-expired notice and redirects to `/login`
- 403 and other API failures are rejected unhandled so the caller can show the backend message

**API error handling**:
- Every API call must be wrapped in `try/catch`; in `catch`, call `notifyError(error, t('...'))`
- Never call `ElMessage.error(t('...'))` for an API failure; it discards the backend code/message
- Never display `err.message` directly — use `notifyError`, which localizes network/timeout/status fallbacks
- `notifyError` prefers the backend `message`, appends the backend `code` only for 5xx, and groups identical toasts
- Silent catches are allowed only for non-critical background/type-ahead loads; state the reason in a comment
- `ElMessage.error` remains appropriate for non-API failures such as clipboard errors
- Non-query async flows such as dialog submissions must still reset loading in `finally` and keep dialogs open on submit failure

**OpenAPI type generation**:
- `src/api/openapi.types.ts` is generated with `pnpm api:types` from `../docs/api/openapi.json`; never edit it manually
- After backend OpenAPI changes, regenerate both the backend OpenAPI snapshot and frontend types
- Prefer generated schema types when introducing or tightening API types; keep runtime calls in `api/http.ts` so authentication and error behavior stay centralized

**Server state**:
- Use `@tanstack/vue-query` for new list/detail reads instead of hand-written `loadXxx`/`loading` state
- Define shared query keys in `api/query-keys.ts`; invalidate by stable key prefix after creates, updates, and deletes
- Use `isPending` for first-load UI and `isFetching` when background refreshes should also show progress
- Use `placeholderData: keepPreviousData` for paginated tables so rows do not disappear while changing pages
- Query errors are reported by the shared query client; mutations still use their own contextual `notifyError`

**Charts**:
- Use `BaseChart` (`vue-echarts`) for operational charts; keep `echarts/core` imports limited to the chart types/components actually used
- `BaseChart` applies the shared `components/chart/xiaoaiEchartsTheme.ts` theme. Use its defaults and the `--chart-*` tokens in `styles/tokens.css` so light/dark palettes stay consistent; reserve series-specific colors for data semantics.
- Charts must visualize real API data; do not add decorative or hard-coded data series

**Domain API conventions**:
- VO types extend `BaseResourceVO`; field names `snake_case`
- `Create*Request` / `Update*Request` types co-located in the same file
- URL path params use `encodeURIComponent()`
- Functions accept optional `signal?: AbortSignal`

```ts
interface FooVO extends BaseResourceVO { ... }
interface CreateFooRequest { ... }

export function listFoos(page: number, size: number, keyword?: string, signal?: AbortSignal): Promise<PageResponse<FooVO>>
export function createFoo(body: CreateFooRequest, signal?: AbortSignal): Promise<IdResponse>
export function updateFoo(id: string, body: UpdateFooRequest, signal?: AbortSignal): Promise<IdResponse>
export function deleteFoo(id: string, signal?: AbortSignal): Promise<IdResponse>
```

## Components

Always `<script setup lang="ts">`. Components use `PascalCase` in templates.

**Props/Emits** — always TypeScript interface syntax, not runtime option objects:
```ts
interface Props { modelValue: boolean; item?: FooVO | null }
interface Emits {
  (e: 'update:modelValue', value: boolean): void
  (e: 'success'): void
}
defineProps<Props>()
defineEmits<Emits>()
```

**Dialog v-model** — use `computed` get/set:
```ts
const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})
```

**Form validation** — always use Element Plus `FormRules`, never write custom validation logic. Form ref typed as `FormInstance`, expose `validate()` / `resetValidation()` via `defineExpose`.

**Edit mode** — watch the item prop to populate/reset form:
```ts
watch(() => props.item, (val) => {
  if (val) formData.value = { ...val }
  else resetForm()
}, { immediate: true })
```

## Pages

### Standard CRUD Pattern

```ts
const searchKeyword = ref('')
const appliedKeyword = ref('')
const page = ref(1)
const pageSize = ref(10)

const queryClient = useQueryClient()
const queryKey = computed(() => fooKeys.list(page.value, pageSize.value, appliedKeyword.value))
const { data, isFetching, refetch } = useQuery({
  queryKey,
  queryFn: ({ signal }) => listFoos(page.value, pageSize.value, appliedKeyword.value, signal),
  placeholderData: keepPreviousData,
})

const loading = computed(() => isFetching.value)
const list = computed(() => data.value?.data || [])
const total = computed(() => data.value?.total ?? 0)

const handleSearch = () => {
  const isSameQuery = appliedKeyword.value === searchKeyword.value && page.value === 1
  appliedKeyword.value = searchKeyword.value
  page.value = 1
  if (isSameQuery) void refetch()
}
const handleCreate = () => { currentItem.value = null; dialogVisible.value = true }
const handleEdit = (item: T) => { currentItem.value = { ...item }; dialogVisible.value = true }
const handleDialogSuccess = () => {
  dialogVisible.value = false
  queryClient.invalidateQueries({ queryKey: fooKeys.lists() })
}
```

### Delete Confirmation

Always use `ElMessageBox.confirm` with `type: 'warning'`. Check `error !== 'cancel'` before showing error messages.

### File-based Routing

Pages use `<route lang="yaml">` for route meta:
```vue
<route lang="yaml">
meta:
  activeMenu: /subjects
</route>
```

**Typed route params**: `const route = useRoute('/datasources/[id]/tables/')` gives typed `route.params.id`.

## State Management (Pinia)

Setup syntax only. Pattern:
```ts
export const useXxxStore = defineStore('xxx', () => {
  const data = ref<T | null>(null)
  const loading = ref(false)

  const isLoaded = computed(() => data.value !== null)

  const load = async () => {
    loading.value = true
    try { data.value = await api() }
    catch (e) { console.error(e) }
    finally { loading.value = false }
  }

  return { data, loading, isLoaded, load }
})
```

## Routing

**Auth guard** in `main.ts`: public paths are `/login` and `/register`. Authenticated users on public paths redirect to `/`, unauthenticated users elsewhere redirect to `/login`.

## i18n

- Lazy-loaded locale files, language persists in localStorage
- Usage: `const { t } = useI18n()` → `t('common.cancel')`, `t('common.confirmDelete', { name })`
- Key naming: nested by feature — `common.*`, `auth.*`, `datasource.*`, `subject.*`, `tableInfo.*`, `layout.*`

## Styling

- **TailwindCSS 4** atomic classes first (`flex items-center gap-4 p-5`)
- **Scoped styles** only for overrides that Tailwind can't express
- Element Plus theme via CSS vars: `var(--ep-bg-color)`, `var(--ep-fill-color-light)`, etc.
- Dark mode via `@vueuse/core` (`useDark`/`useToggle`), exported from `~/composables/dark.ts`

## Layout

- Auth pages (`/login`, `/register`): `RouterView` directly, no layout
- All other pages: `BaseHeader` + `BaseSide` + `RouterView`
- Sidebar active state: driven by route `meta.activeMenu`
- Height: `calc(100vh - var(--ep-menu-item-height) - 4px)`

## Error Handling

Every async operation: try/catch with `console.error` + `ElMessage.error`. Always `finally { loading.value = false }`.

## Console Logging

- `console.error` / `console.log` messages use **English only** — never Chinese (logs are developer-facing artifacts).
- User-facing text always goes through i18n `t('key')`, never hardcoded in logs.

## Key Rules Summary

| Rule | Detail |
|------|--------|
| SFC | `<script setup lang="ts">` |
| Component naming | `PascalCase` in templates |
| JSON vs local types | `snake_case` for API, `camelCase` for local |
| HTTP | Only via `get/post/put/del` from `api/http.ts` |
| State | Pinia setup syntax, `ref`+`computed`+async |
| Styling | TailwindCSS 4 atomic classes |
| I18n | `t('key')` for all user-facing text |
| Props/Emits | TypeScript interfaces, not runtime option objects |
| Dialogs | `v-model` with computed get/set |
| Form validation | Element Plus `FormRules`, no custom validation |
| Deletion | `ElMessageBox.confirm` + `error !== 'cancel'` guard |
| Pagination | Search resets page to 1 |
| Composables | Import from the file, never the `~/composables` barrel |
| Tests | `__tests__/*.test.ts` next to the source |
| Component size | Split past ~500 lines when the feature next changes |
