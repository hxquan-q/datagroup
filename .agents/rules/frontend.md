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
| UI | `components/ui/` | shadcn-vue components on Reka UI, restyled to the console tokens: the control and overlay layer for every page. Add new ones through the CLI (`components.json`), then align them with the existing ones (pill buttons, 30/26px desktop controls, `--shadow-overlay`, `useOverlayZIndex`). Not auto-registered: import explicitly. |
| Vendored | `components/ai-elements/` | AI Elements sources for the chat UI. Update them through the CLI; do not hand-edit. Not auto-registered: import explicitly. |
| Common | `components/common/`, `components/layouts/` | Cross-feature shells and widgets built on Element Plus (`DataTableShell`, `DetailPageShell`, `SectionNav`, `SegmentedTabs`, `AuthDialog`, charts, editors) and the app layout. |
| Feature | `components/<feature>/` | Business components for one domain (`datasource`, `mcp-service`, `subject`, `assistant`). |
| Page | `pages/` | Route params, data fetching, and page layout. Compose feature and common components. |

Rules:

- Pages and business components take controls and overlays from `components/ui/` and page blocks from `components/common/`. Element Plus stays for tables, date pickers, trees, pagination and cascaders; existing Element Plus controls move to `components/ui/` when their page is redesigned. Chat views import `components/ai-elements/` explicitly.
- The shared console palette and Element Plus `--ep-*` aliases are defined in `styles/tokens.css`. shadcn theme tokens in `styles/tailwind.css` consume those aliases so `ui/` and `ai-elements/` follow the same light and dark palette.

## Code Organization

- **Composables**: import each composable from its own file, e.g. `import { formatDateTime } from "~/composables/datetime"`. There is no `~/composables` barrel; importing it is an ESLint error (`no-restricted-imports`). A barrel would put every composable and its dependencies into the import graph of any module that needs one of them, e.g. the startup `BaseHeader` loading table APIs through `useTablePicker`.
- **Tests**: Vitest unit tests live in a `__tests__/` directory next to the source they cover, are named `*.test.ts`, and import the source through `../`. `pnpm test` runs them.
- **Component size**: once a component grows past about 500 lines, split it into feature subcomponents or composables the next time that feature changes. There is no `max-lines` lint rule, and existing large components are not split in standalone refactors.

## Lint and Format

- `pnpm lint` runs ESLint (Vue recommended + TypeScript recommended). `pnpm lint:fix` applies autofixes.
- `pnpm format` / `pnpm format:check` run Prettier: double quotes, semicolons, `printWidth` 100.
- `components/ui/` and `components/ai-elements/` (shadcn style: no semicolons) and generated files (`*.d.ts`, `openapi.types.ts`, `.eslintrc-auto-import.json`) are excluded from both.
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
- 401 on `POST /v1/auth/login` is surfaced by the page; any other 401 shows a session-expired notice and redirects to `/login` (no redirect when already on `/login`)
- 403 `AUTH010` is marked handled and navigates the whole page to `/change-password`; other 403 and API failures are rejected unhandled so the caller can show the backend message

**API error handling**:
- Every API call must be wrapped in `try/catch`; in `catch`, call `notifyError(error, t('...'))`
- Never call `ElMessage.error(t('...'))` for an API failure; it discards the backend code/message
- Never display `err.message` directly — use `notifyError`, which localizes network/timeout/status fallbacks
- `notifyError` prefers the backend `message`, appends the backend `code` only for 5xx, and shows it with `toast.error` from `vue-sonner`; identical messages update one toast instead of stacking
- Silent catches are allowed only for non-critical background/type-ahead loads; state the reason in a comment
- For non-API feedback such as clipboard errors or a saved notice, call `toast` from `vue-sonner` directly (`toast.error`, `toast.success`). Existing `ElMessage` calls move to `toast` when their page is redesigned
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

**Form validation** — new and redesigned forms use vee-validate with a zod schema: `useForm({ validationSchema: toTypedSchema(schema) })` with `toTypedSchema` from `~/lib/form-schema` (`@vee-validate/zod` only supports zod 3), and the `FormField` / `FormItem` / `FormLabel` / `FormControl` / `FormMessage` blocks from `components/ui/form`. Messages come from i18n. Forms still on `el-form` keep Element Plus `FormRules` until their page is redesigned; never write custom validation logic.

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

Use `confirm()` from `~/composables/confirm`; it resolves `false` on cancel or Escape, so there is no cancel error to filter:

```ts
if (!(await confirm({ title: t("common.confirmDelete", { name }), tone: "danger" }))) return;
```

确认操作统一走 `confirm()`。涉及删除或覆盖的操作使用 `tone: "danger"`，默认焦点在取消按钮。仅需一个输入值的确认可以传 `input`，初始焦点在输入框。完整表单使用 `Dialog`，复杂编辑按[设计入口](../../DESIGN.md)选择已有子路由模板。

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

The auth guard lives in `plugins/route-guard.ts` and is installed from `main.ts` (`installRouteGuard(router)`). Public paths are `/login`. Authenticated users on public paths redirect to `/`, unauthenticated users elsewhere redirect to `/login`.

The guard reads the role from the account returned by `/v1/auth/me` (`authStore.fetchUser()`, stored in `stores/auth.ts`). When the session is logged in but the user is not loaded yet, the guard waits for that request before judging access, so refreshing an admin page stays on the page. A failed user request shows a retry toast and cancels the navigation instead of treating the visitor as an ordinary user.

Mark administrator-only routes with `<route lang="yaml">meta: { admin: true }</route>` (for example `datasources`, `mcp-services`, `settings/assistant/*`, `settings/network-access`, `people`, and the subject `dictionary`, `relations`, `validation`, `impact`, `settings`, `members` and editor routes). Vue Router merges parent and child meta, but each admin child page still declares the flag on its own file. The guard returns `/` for a non-administrator. Components test the role with `authStore.isAdmin`, which is derived from `user.role === "ADMIN"`.

Sidebar navigation lives in `components/layouts/workspaceNavigation.ts`; entries carry `admin: true` so `BaseSide` renders them greyed out and unfocusable for non-administrators. `useIdlePrefetch` prefetches only shared directories for non-administrators.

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

- Auth pages (`/login`): `RouterView` directly, no layout
- All other pages: `BaseHeader` + `BaseSide` + `RouterView`
- Sidebar active state: driven by route `meta.activeMenu`
- Sidebar width is fixed at `216px` (`--console-sidebar-size`) with no collapse; below 768px it opens as a sheet. The Q&A history column lives inside `ConversationWorkspaceShell`, not the sidebar.
- Height: `100vh` grid rows (fixed header, remaining body) owned by `AppShell`

## Error Handling

Every async operation: try/catch with `notifyError` for API failures (see API Layer) or `toast.error` for other failures. Always `finally { loading.value = false }`.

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
| Form validation | vee-validate + zod via `toTypedSchema`, no custom validation |
| Deletion | `confirm({ tone: "danger" })` from `~/composables/confirm` |
| Pagination | Search resets page to 1 |
| Composables | Import from the file, never the `~/composables` barrel |
| Tests | `__tests__/*.test.ts` next to the source |
| Component size | Split past ~500 lines when the feature next changes |
