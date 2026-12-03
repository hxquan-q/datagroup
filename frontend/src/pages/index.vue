<script setup lang="ts">
import { computed } from "vue";
import { useI18n } from "vue-i18n";
import { useRouter } from "vue-router";
import { useQuery } from "@tanstack/vue-query";
import {
  ArrowUpRight,
  BookOpen,
  Cable,
  Database,
  Layers,
  ShieldCheck,
  Sparkles,
  SquareTerminal,
  Zap,
} from "@lucide/vue";
import { getDashboardOverview, type DashboardDailyCount } from "~/api/dashboard";
import { listMcpServices } from "~/api/mcp-service";
import { dashboardKeys, mcpServiceKeys } from "~/api/query-keys";

const { t, locale } = useI18n();
const router = useRouter();

const docLink = computed(() => (locale.value === "en" ? "/docs/en/" : "/docs/"));
const { data: overview, isPending: overviewPending } = useQuery({
  queryKey: dashboardKeys.overview(15),
  queryFn: ({ signal }) => getDashboardOverview(15, signal),
  staleTime: 0,
});
const { data: featuredPage, isPending: featuredPending } = useQuery({
  queryKey: mcpServiceKeys.featured(),
  queryFn: ({ signal }) => listMcpServices(1, 1, undefined, undefined, signal),
  staleTime: 0,
});

const loadingStats = computed(() => overviewPending.value);
const loadingFeatured = computed(() => featuredPending.value);
const datasourceCount = computed(() => overview.value?.data_sources?.total ?? 0);
const subjectCount = computed(() => overview.value?.subjects?.total ?? 0);
const mcpServiceCount = computed(() => overview.value?.mcp_services?.total ?? 0);
const featuredService = computed(() => featuredPage.value?.data?.[0] || null);

function sparkPoints(points: DashboardDailyCount[]) {
  return points.map((item) => ({ label: item.date ?? "", value: item.count ?? 0 }));
}

const onboardingSteps = computed(() => [
  {
    id: "datasource",
    icon: Database,
    title: t("home.onboarding.step1"),
    desc: t("home.onboarding.step1Desc"),
    path: "/datasources",
    done: datasourceCount.value > 0,
  },
  {
    id: "subject",
    icon: Layers,
    title: t("home.onboarding.step2"),
    desc: t("home.onboarding.step2Desc"),
    path: "/subjects",
    done: subjectCount.value > 0,
  },
  {
    id: "metrics",
    icon: ShieldCheck,
    title: t("home.onboarding.step3"),
    desc: t("home.onboarding.step3Desc"),
    path: "/subjects",
    done: subjectCount.value > 0,
  },
  {
    id: "publish",
    icon: Cable,
    title: t("home.onboarding.step4"),
    desc: t("home.onboarding.step4Desc"),
    path: featuredService.value ? `/mcp-services/${featuredService.value.id}` : "/mcp-services",
    done: mcpServiceCount.value > 0,
  },
]);

const modules = computed(() => {
  return [
    {
      id: "datasource",
      icon: Database,
      title: t("home.workflow.step1Title"),
      desc: t("home.workflow.step1Desc"),
      statLabel: t("home.stats.dataSources"),
      count: datasourceCount.value,
      trend: overview.value?.data_sources?.daily_created || [],
      color: "var(--brand-primary)",
      path: "/datasources",
    },
    {
      id: "subject",
      icon: Layers,
      title: t("home.workflow.step2Title"),
      desc: t("home.workflow.step2Desc"),
      statLabel: t("home.stats.subjects"),
      count: subjectCount.value,
      trend: overview.value?.subjects?.daily_created || [],
      color: "var(--brand-primary)",
      path: "/subjects",
    },
    {
      id: "mcp",
      icon: SquareTerminal,
      title: t("home.workflow.step3Title"),
      desc: t("home.workflow.step3Desc"),
      statLabel: t("home.stats.mcpServices"),
      count: mcpServiceCount.value,
      trend: overview.value?.mcp_services?.daily_created || [],
      color: "var(--brand-primary)",
      path: "/mcp-services",
    },
  ];
});

const features = computed(() => [
  {
    icon: ShieldCheck,
    title: t("home.features.security"),
    desc: t("home.features.securityDesc"),
  },
  {
    icon: Sparkles,
    title: t("home.features.semanticPrecision"),
    desc: t("home.features.semanticPrecisionDesc"),
  },
  {
    icon: Cable,
    title: t("home.features.flexibleIntegration"),
    desc: t("home.features.flexibleIntegrationDesc"),
  },
]);

function go(path: string) {
  router.push(path);
}
</script>

<template>
  <div class="home-page">
    <section class="hero-panel">
      <div class="hero-copy">
        <div class="eyebrow">
          <span class="eyebrow-dot"></span>
          {{ t("home.consoleLabel") }}
        </div>
        <h1>{{ t("home.heroTitle") }}</h1>
        <p>{{ t("home.heroDesc") }}</p>
        <div class="hero-actions">
          <el-button type="primary" size="large" @click="go('/datasources')">
            {{ t("home.primaryAction") }}
          </el-button>
          <el-button
            size="large"
            plain
            :icon="BookOpen"
            tag="a"
            :href="docLink"
            target="_blank"
            rel="noopener"
          >
            {{ t("home.docLink") }}
          </el-button>
        </div>
      </div>

      <div class="hero-visual">
        <div class="signal-card">
          <div class="signal-card-header"><span></span><span></span><span></span></div>
          <div v-if="loadingFeatured" class="signal-service signal-empty">
            <div class="service-icon"><Zap :size="17" /></div>
            <div class="signal-service-copy">
              <span class="text-skeleton text-skeleton-title"></span>
              <span class="text-skeleton text-skeleton-endpoint"></span>
            </div>
          </div>
          <div v-else-if="featuredService" class="signal-service">
            <div class="service-icon"><Zap :size="17" /></div>
            <div class="signal-service-copy">
              <strong>{{ featuredService.name }}</strong>
              <small :title="featuredService.endpoint_path">{{
                featuredService.endpoint_path
              }}</small>
            </div>
            <em :data-status="featuredService.status">{{ featuredService.status }}</em>
          </div>
          <div v-else class="signal-service signal-empty">
            <div class="service-icon"><Zap :size="17" /></div>
            <div class="signal-service-copy">
              <strong>{{ t("home.noServiceTitle") }}</strong>
              <small>{{ t("home.noServiceHint") }}</small>
            </div>
          </div>
          <div class="signal-grid">
            <div>
              <b>{{ datasourceCount }}</b><span>{{ t("home.stats.dataSources") }}</span>
            </div>
            <div>
              <b>{{ subjectCount }}</b><span>{{ t("home.stats.subjects") }}</span>
            </div>
            <div>
              <b>{{ mcpServiceCount }}</b><span>{{ t("home.stats.mcpServices") }}</span>
            </div>
          </div>
        </div>
      </div>
    </section>

    <section class="module-grid" :aria-label="t('home.modulesLabel')">
      <article
        v-for="module in modules"
        :key="module.id"
        class="module-card"
        @click="go(module.path)"
      >
        <div class="module-topline">
          <span class="module-icon"><component :is="module.icon" :size="20" /></span>
          <router-link
            class="module-arrow"
            :to="module.path"
            :aria-label="`${t('home.openModule')}: ${module.statLabel}`"
            @click.stop
          >
            <ArrowUpRight :size="17" />
          </router-link>
        </div>
        <div class="module-stat-row">
          <div class="module-count">
            <span v-if="loadingStats" class="count-skeleton"></span>
            <template v-else>{{ module.count }}</template>
          </div>
          <div v-if="!loadingStats && module.trend.length" class="module-sparkline-wrap">
            <div
              class="module-sparkline"
              role="img"
              :aria-label="`${module.statLabel}: ${t('home.stats.creationTrend')}`"
            >
              <SparklineChart
                :points="sparkPoints(module.trend)"
                :color="module.color"
                :height="42"
              />
            </div>
            <div @click.stop @keydown.enter.stop @keydown.space.stop>
              <el-popover placement="bottom-end" :width="230" trigger="click">
                <template #reference>
                  <button
                    type="button"
                    class="module-trend-caption"
                    :aria-label="`${module.statLabel}: ${t('home.stats.creationTrend')}`"
                  >
                    {{ t("home.stats.trendCaption") }}
                  </button>
                </template>
                <div
                  class="module-trend-table-wrap"
                  tabindex="0"
                  :aria-label="`${module.statLabel}: ${t('home.stats.creationTrend')}`"
                >
                  <table class="module-trend-table">
                    <thead>
                      <tr>
                        <th scope="col">{{ t("home.stats.trendDate") }}</th>
                        <th scope="col">{{ t("home.stats.trendCount") }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      <tr v-for="point in module.trend" :key="point.date">
                        <td>{{ point.date }}</td>
                        <td>{{ point.count }}</td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </el-popover>
            </div>
          </div>
        </div>
        <h2>{{ module.statLabel }}</h2>
        <p>{{ module.desc }}</p>
      </article>
    </section>

    <section class="workflow-panel">
      <div class="section-heading">
        <div>
          <span class="section-kicker">{{ t("home.workflowKicker") }}</span>
          <h2>{{ t("home.workflow.title") }}</h2>
          <p>{{ t("home.workflowSubtitle") }}</p>
        </div>
      </div>
      <div class="workflow-steps">
        <button
          v-for="(module, index) in onboardingSteps"
          :key="module.id"
          type="button"
          class="workflow-step"
          @click="go(module.path)"
        >
          <span class="step-index">0{{ index + 1 }}</span>
          <span class="step-icon"><component :is="module.icon" :size="18" /></span>
          <span class="step-copy">
            <strong>{{ module.title }}</strong>
            <small>{{ module.desc }}</small>
          </span>
          <span class="step-status" :class="{ done: module.done }">{{
            module.done ? t("home.onboarding.done") : t("home.onboarding.pending")
          }}</span>
        </button>
      </div>
    </section>

    <section class="feature-grid">
      <article v-for="feature in features" :key="feature.title" class="feature-card">
        <span class="feature-icon"><component :is="feature.icon" :size="17" /></span>
        <div>
          <h3>{{ feature.title }}</h3>
          <p>{{ feature.desc }}</p>
        </div>
      </article>
    </section>
  </div>
</template>

<style scoped>
.home-page {
  width: min(1180px, 100%);
  margin: 0 auto;
  padding: 24px 28px 40px;
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.hero-panel {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(360px, 0.95fr);
  gap: 28px;
  overflow: hidden;
  padding: 32px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
}

.hero-copy {
  align-self: center;
  max-width: 590px;
}

.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  letter-spacing: 0.04em;
}

.eyebrow-dot {
  width: 7px;
  height: 7px;
  border-radius: var(--radius-pill);
  background: var(--ink-muted);
}

.hero-copy h1 {
  margin: 16px 0 12px;
  color: var(--ep-text-color-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  line-height: 1.25;
}

.hero-copy p {
  margin: 0;
  max-width: 560px;
  color: var(--ep-text-color-regular);
  font-size: var(--font-size-body);
  line-height: 1.75;
}

.hero-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 22px;
}

.hero-actions :deep(.el-button),
.hero-actions :deep(.ep-button) {
  height: 42px;
  padding-inline: 20px;
  border-radius: var(--radius-pill);
  font-weight: 500;
}

.hero-visual {
  position: relative;
  min-height: 216px;
  display: grid;
  place-items: center;
}

.signal-card {
  position: relative;
  width: min(390px, 100%);
  padding: 18px;
  border-inline-start: 1px solid var(--stroke-default);
  color: var(--ink-primary);
}

.signal-card-header {
  display: flex;
  gap: 6px;
  margin-bottom: 18px;
}

.signal-card-header span {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--stroke-strong);
}

.signal-card-header span:first-child {
  background: var(--ink-secondary);
}

.signal-service {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
  padding: 14px;
  border-block-end: 1px solid var(--stroke-default);
}

.service-icon {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  color: var(--ink-secondary);
}

.signal-service-copy {
  min-width: 0;
}

.signal-service strong,
.signal-service small {
  display: block;
  overflow-wrap: anywhere;
}

.signal-service strong {
  font-size: var(--font-size-body);
}
.signal-service small {
  margin-top: 3px;
  color: var(--ink-secondary);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.signal-service em {
  padding: 3px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-style: normal;
  font-weight: 600;
  white-space: nowrap;
}

.signal-service em[data-status="PUBLISHED"] {
  background: var(--ep-color-success-light-9);
  color: var(--status-success);
}

.signal-service em[data-status="DISABLED"] {
  background: var(--ep-color-warning-light-9);
  color: var(--status-warning);
}

.signal-empty {
  grid-template-columns: auto minmax(0, 1fr);
}

.text-skeleton {
  display: block;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.text-skeleton-title {
  width: 132px;
  height: 14px;
}

.text-skeleton-endpoint {
  width: 176px;
  max-width: 100%;
  height: 11px;
  margin-top: 7px;
}

.signal-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
  margin-top: 12px;
}

.signal-grid div {
  padding: 12px;
  border-inline-start: 1px solid var(--stroke-default);
}

.signal-grid b,
.signal-grid span {
  display: block;
}

.signal-grid b {
  color: var(--ink-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
}
.signal-grid span {
  margin-top: 3px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
}

.module-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 24px;
}

.module-card {
  position: relative;
  min-height: 196px;
  padding: 24px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-card);
  background: var(--surface-default);
  box-shadow: var(--shadow-card);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    border-color var(--xiaoai-motion),
    box-shadow var(--xiaoai-motion);
}

.module-card:hover {
  transform: translateY(-4px);
  border-color: var(--stroke-strong);
  box-shadow: var(--shadow-card-hover);
}

.module-card:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 3px;
}

.module-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.module-icon,
.feature-icon,
.step-icon {
  display: grid;
  place-items: center;
  color: var(--ink-secondary);
}

.module-icon {
  width: 42px;
  height: 42px;
}

.module-arrow {
  display: grid;
  place-items: center;
  padding: 4px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: var(--ep-text-color-placeholder);
  cursor: pointer;
  transition:
    transform var(--xiaoai-motion),
    color var(--xiaoai-motion);
}

.module-arrow:focus-visible {
  outline: 2px solid var(--ep-color-primary);
  outline-offset: 2px;
}

.module-card:hover .module-arrow {
  color: var(--brand-link);
  transform: translate(2px, -2px);
}

.module-stat-row {
  display: flex;
  align-items: end;
  justify-content: space-between;
  gap: 14px;
  margin-top: 16px;
}

.module-sparkline-wrap {
  width: 112px;
  flex: 0 0 112px;
  text-align: right;
}

.module-sparkline {
  height: 42px;
}

.module-trend-caption {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--ink-muted);
  cursor: pointer;
  font-size: var(--font-size-support);
  line-height: 1.2;
  text-decoration: underline dotted;
  text-underline-offset: 2px;
}

.module-trend-caption:hover {
  color: var(--brand-link);
}

.module-trend-caption:focus-visible {
  border-radius: var(--radius-pill);
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.module-trend-table-wrap {
  max-height: 190px;
  overflow-y: auto;
}

.module-trend-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--font-size-support);
}

.module-trend-table th,
.module-trend-table td {
  padding: 5px 6px;
  text-align: left;
}

.module-trend-table th {
  color: var(--ink-secondary);
  font-weight: 600;
}

.module-trend-table td {
  color: var(--ep-text-color-regular);
}

.module-trend-table th:last-child,
.module-trend-table td:last-child {
  text-align: right;
}

.module-count {
  color: var(--ink-primary);
  font-size: var(--font-size-page);
  font-weight: 600;
  letter-spacing: -0.02em;
  line-height: 1;
}

.count-skeleton {
  display: inline-block;
  width: 54px;
  height: 34px;
  border-radius: var(--radius-control);
  background: var(--ep-fill-color);
}

.module-card h2 {
  margin: 10px 0 0;
  color: var(--ink-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
}

.module-card p {
  margin: 10px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
  line-height: 1.55;
}

.workflow-panel {
  padding: 24px;
  border: 1px solid var(--ep-border-color-lighter);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.section-heading {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
}

.section-kicker {
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}

.section-heading h2 {
  margin: 5px 0 0;
  color: var(--ep-text-color-primary);
  font-size: var(--font-size-section);
  font-weight: 600;
  letter-spacing: -0.02em;
}

.section-heading p {
  margin: 6px 0 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-body);
}

.step-status {
  margin-left: auto;
  padding: 3px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-subtle);
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  font-weight: 600;
  white-space: nowrap;
}

.step-status.done {
  background: var(--ep-color-success-light-9);
  color: var(--ep-color-success);
}

/* Four steps always balance: 4-wide, 2x2 mid, stacked narrow — never an orphaned row. */
.workflow-steps {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

/* Content width is viewport minus the fixed sidebar, so the 2x2 fallback
   must trigger well before the cards would squeeze below ~280px each. */
@media (max-width: 1400px) {
  .workflow-steps {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.workflow-step {
  display: grid;
  grid-template-columns: auto auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
  padding: 14px;
  border: 0;
  border-block-start: 1px solid var(--stroke-default);
  border-radius: var(--radius-control);
  background: transparent;
  color: inherit;
  cursor: pointer;
  text-align: left;
  transition: all var(--xiaoai-motion);
}

.workflow-step:hover {
  border-color: var(--stroke-strong);
  background: var(--surface-subtle);
}

.step-index {
  color: var(--ink-muted);
  font-family: var(--font-mono);
  font-size: var(--font-size-support);
  font-weight: 600;
}

.step-icon {
  width: 34px;
  height: 34px;
}

.step-copy strong,
.step-copy small {
  display: block;
}

.step-copy strong {
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}

.step-copy small {
  margin-top: 3px;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.45;
}

.feature-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.feature-card {
  display: flex;
  gap: 12px;
  padding: 16px;
  border: 1px solid var(--stroke-default);
  border-radius: var(--radius-panel);
  background: var(--surface-default);
}

.feature-icon {
  width: 34px;
  height: 34px;
  flex: 0 0 auto;
}

.feature-card h3 {
  margin: 1px 0 5px;
  color: var(--ink-primary);
  font-size: var(--font-size-body);
  font-weight: 600;
}

.feature-card p {
  margin: 0;
  color: var(--ink-secondary);
  font-size: var(--font-size-support);
  line-height: 1.55;
}

@media (max-width: 1180px) {
  .hero-panel {
    padding: 24px;
  }
}

@media (max-width: 980px) {
  .hero-panel {
    grid-template-columns: 1fr;
  }

  .hero-visual {
    min-height: 210px;
  }

  .module-grid,
  .workflow-steps,
  .feature-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .home-page {
    padding: 20px 14px 32px;
  }

  .hero-panel {
    padding: 28px 20px;
  }
}
</style>
