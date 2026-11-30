<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useLocalStorage } from "@vueuse/core";
import { useQueryClient } from "@tanstack/vue-query";
import { ElMessage, ElMessageBox } from "element-plus";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import type { McpServiceVO } from "~/api/mcp-service";
import { notifyError } from "~/api/http";
import { deleteMcpService, listMcpServices } from "~/api/mcp-service";
import { mcpUsageKeys } from "~/api/query-keys";
import { LayoutGrid, Plus, RefreshCw as Refresh, Table2 } from "@lucide/vue";
import AuthDialog from "~/components/common/AuthDialog.vue";
import DataTableShell from "~/components/common/DataTableShell.vue";
import ListToolbar from "~/components/common/ListToolbar.vue";
import McpServiceCardGrid from "~/components/mcp-service/McpServiceCardGrid.vue";
import McpServiceTable from "~/components/mcp-service/McpServiceTable.vue";
import { useListRoute } from "~/composables/useWorkspaceRoute";

const { t } = useI18n();
const router = useRouter();

const queryClient = useQueryClient();
const loading = ref(false);
const serviceList = ref<McpServiceVO[]>([]);
const dialogVisible = ref(false);
const listRoute = useListRoute();
const searchKeyword = ref(listRoute.initial.keyword);
const statusFilter = ref(listRoute.initial.status);

const page = ref(listRoute.initial.page);
const pageSize = ref(listRoute.initial.size);
const total = ref(0);

const statusOptions = computed(() => [
  { label: t("mcpService.status.draft"), value: "DRAFT" },
  { label: t("mcpService.status.published"), value: "PUBLISHED" },
  { label: t("mcpService.status.disabled"), value: "DISABLED" },
]);

const activeFilters = computed(
  () => Number(Boolean(searchKeyword.value)) + Number(Boolean(statusFilter.value)),
);

const viewMode = useLocalStorage<"table" | "cards">("xiaoai.mcpServices.view", "table");

const loadServices = async () => {
  try {
    loading.value = true;
    listRoute.sync(searchKeyword.value, page.value, pageSize.value, statusFilter.value);
    const response = await listMcpServices(
      page.value,
      pageSize.value,
      searchKeyword.value || undefined,
      statusFilter.value || undefined,
    );
    serviceList.value = response.data || [];
    total.value = response.total ?? 0;
  } catch (error) {
    console.error("Failed to load MCP services:", error);
    notifyError(error, t("common.loadFailed"));
  } finally {
    loading.value = false;
  }
};

const handleSearch = () => {
  page.value = 1;
  loadServices();
};

const handleClearSearch = () => {
  searchKeyword.value = "";
  statusFilter.value = "";
  page.value = 1;
  loadServices();
};

const handleRefresh = () => {
  void queryClient.invalidateQueries({ queryKey: mcpUsageKeys.all });
  loadServices();
};

const handlePageChange = (p: number) => {
  page.value = p;
  loadServices();
};

const handlePageSizeChange = (ps: number) => {
  pageSize.value = ps;
  page.value = 1;
  loadServices();
};

const handleCreate = () => {
  dialogVisible.value = true;
};

const handleDetail = (service: McpServiceVO) => {
  router.push(
    listRoute.toDetail(
      `/mcp-services/${service.id}`,
      searchKeyword.value,
      page.value,
      pageSize.value,
      statusFilter.value,
    ),
  );
};

const authDialogVisible = ref(false);
const authResourceId = ref("");

const handleAuthorize = (service: McpServiceVO) => {
  authResourceId.value = service.id;
  authDialogVisible.value = true;
};

const handleDelete = async (service: McpServiceVO) => {
  try {
    await ElMessageBox.confirm(
      t("mcpService.deleteConfirmMessage", { name: service.name }),
      t("common.warning"),
      {
        confirmButtonText: t("common.confirm"),
        cancelButtonText: t("common.cancel"),
        type: "warning",
      },
    );
    await deleteMcpService(service.id);
    ElMessage.success(t("mcpService.deleteSuccess"));
    // 删除的是当前页最后一条时回退一页，避免停留在空页
    if (serviceList.value.length === 1 && page.value > 1) {
      page.value -= 1;
    }
    loadServices();
  } catch (error: any) {
    console.error("Failed to delete service:", error);
    notifyError(error, t("common.operationFailed"));
  }
};

const handleDialogSuccess = (id: string) => {
  dialogVisible.value = false;
  router.push(
    listRoute.toDetail(
      `/mcp-services/${id}`,
      searchKeyword.value,
      page.value,
      pageSize.value,
      statusFilter.value,
    ),
  );
};

onMounted(() => {
  loadServices();
});
</script>

<template>
  <div class="list-page">
    <div class="page-heading">
      <div>
        <h1>{{ t("mcpService.title") }}</h1>
        <p>{{ t("mcpService.listSubtitle") }}</p>
      </div>
      <div class="heading-actions">
        <div class="view-toggle" role="group" :aria-label="t('mcpService.viewToggle')">
          <button
            type="button"
            class="view-toggle-btn"
            :class="{ active: viewMode === 'table' }"
            :aria-label="t('mcpService.viewTable')"
            :aria-pressed="viewMode === 'table'"
            :title="t('mcpService.viewTable')"
            @click="viewMode = 'table'"
          >
            <Table2 :size="16" />
          </button>
          <button
            type="button"
            class="view-toggle-btn"
            :class="{ active: viewMode === 'cards' }"
            :aria-label="t('mcpService.viewCards')"
            :aria-pressed="viewMode === 'cards'"
            :title="t('mcpService.viewCards')"
            @click="viewMode = 'cards'"
          >
            <LayoutGrid :size="16" />
          </button>
        </div>
        <el-button :icon="Refresh" :loading="loading" @click="handleRefresh">
          {{ t("common.refresh") }}
        </el-button>
        <el-button type="primary" :icon="Plus" @click="handleCreate">
          {{ t("mcpService.createButton") }}
        </el-button>
      </div>
    </div>

    <div v-if="viewMode === 'cards'" class="flex flex-col gap-4">
      <div class="card-toolbar-surface">
        <ListToolbar
          v-model="searchKeyword"
          :placeholder="t('mcpService.searchPlaceholder')"
          @search="handleSearch"
          @clear="handleSearch"
        >
          <el-select
            v-model="statusFilter"
            :placeholder="t('mcpService.status.all')"
            clearable
            class="toolbar-status"
            @change="handleSearch"
          >
            <el-option
              v-for="opt in statusOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-button v-if="activeFilters > 0" link @click="handleClearSearch">
            {{ t("common.clear") }}
          </el-button>
        </ListToolbar>
      </div>
      <div v-loading="loading">
        <McpServiceCardGrid
          :services="serviceList"
          :has-filter="activeFilters > 0"
          @detail="handleDetail"
        />
      </div>
      <div v-if="total > 0" class="card-pagination-bar">
        <span class="total-text">{{ t("common.total", { total }) }}</span>
        <el-pagination
          layout="sizes, prev, pager, next"
          :disabled="loading"
          :current-page="page"
          :page-size="pageSize"
          :page-sizes="[10, 20, 50, 100]"
          :total="total"
          @current-change="handlePageChange"
          @size-change="handlePageSizeChange"
        />
      </div>
    </div>

    <DataTableShell
      v-else
      :loading="loading"
      :total="total"
      :page="page"
      :page-size="pageSize"
      @page-change="handlePageChange"
      @page-size-change="handlePageSizeChange"
    >
      <template #toolbar>
        <ListToolbar
          v-model="searchKeyword"
          :placeholder="t('mcpService.searchPlaceholder')"
          @search="handleSearch"
          @clear="handleSearch"
        >
          <el-select
            v-model="statusFilter"
            :placeholder="t('mcpService.status.all')"
            clearable
            class="toolbar-status"
            @change="handleSearch"
          >
            <el-option
              v-for="opt in statusOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-button v-if="activeFilters > 0" link @click="handleClearSearch">
            {{ t("common.clear") }}
          </el-button>
        </ListToolbar>
      </template>
      <McpServiceTable
        :data="serviceList"
        :has-filter="activeFilters > 0"
        @detail="handleDetail"
        @delete="handleDelete"
        @authorize="handleAuthorize"
      />
    </DataTableShell>

    <AuthDialog
      v-model:visible="authDialogVisible"
      resource-type="MCP_SERVICE"
      :resource-id="authResourceId"
    />

    <McpServiceDialog v-model="dialogVisible" @success="handleDialogSuccess" />
  </div>
</template>

<style scoped>
.toolbar-status {
  flex: 0 1 160px;
}

.view-toggle {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: 8px;
}

.view-toggle-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 28px;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: var(--ep-text-color-secondary);
  cursor: pointer;
  transition:
    background 0.15s ease,
    color 0.15s ease;
}

.view-toggle-btn:hover {
  color: var(--ep-color-primary);
}

.view-toggle-btn.active {
  background: var(--ep-color-primary-light-9);
  color: var(--ep-color-primary);
}

.card-toolbar-surface {
  padding: 14px 16px;
  border: 1px solid var(--xiaoai-surface-border);
  border-radius: var(--xiaoai-surface-radius);
  background: var(--ep-bg-color);
  box-shadow: var(--xiaoai-surface-shadow);
}

.card-pagination-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 2px;
}

.total-text {
  color: var(--ep-text-color-secondary);
  font-size: 14px;
}
</style>
