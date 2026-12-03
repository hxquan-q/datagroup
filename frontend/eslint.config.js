import pluginVue from "eslint-plugin-vue";
import { defineConfigWithVueTs, vueTsConfigs } from "@vue/eslint-config-typescript";
import skipFormatting from "@vue/eslint-config-prettier/skip-formatting";
import autoImport from "./.eslintrc-auto-import.json" with { type: "json" };

// Vendored shadcn-vue / AI Elements sources and generated files are not linted.
const VENDORED = ["src/components/ui/**", "src/components/ai-elements/**"];

const COMPOSABLES_BY_FILE = {
  name: "~/composables",
  message: "Import composables from their own file, e.g. ~/composables/datetime.",
};

const UI_LAYER = {
  regex: "(^~/components/ui|/components/ui|^(\\.\\.?/)+ui)(/|$)",
  message:
    "components/ui is the vendored shadcn-vue layer for AI Elements. Use Element Plus or components/common instead.",
};

// Page content is composed from components/common blocks; see design-system.md §6.6.
const PAGE_SKELETON_ELEMENTS = [
  {
    element: ["el-row", "ElRow", "el-col", "ElCol"],
    message: "Lay out page content with Tailwind grid or flex utilities.",
  },
  {
    element: ["el-card", "ElCard"],
    message: "Use PageSection for a titled region; do not wrap content in another frame.",
  },
  {
    element: ["el-descriptions", "ElDescriptions"],
    message: "Use InfoList for read-only facts.",
  },
];

// Type, radius and table rules from design-system.md §4–5.
// Shadows are not listed: overlays such as menus and popovers may use them.
const OFF_SCALE_CLASSES = [
  // Use text-body (14px), text-xs (12px) or another Tailwind font size.
  "/(^|:)!?text-\\[\\d+(\\.\\d+)?(px|rem)\\]!?$/",
  // rounded-xl maps to --radius-card (24px); larger steps and literal radii are off the pill/card/panel scale.
  "/(^|:)!?rounded(-[a-z]{1,2})?-([2-4]xl|\\[\\d+(\\.\\d+)?(px|rem)\\])!?$/",
];
const STRIPED_TABLE = {
  key: "stripe",
  element: "/^(el-table|ElTable)$/",
  message: "Tables use flat rows with 1px dividers; do not stripe them.",
};

export default defineConfigWithVueTs(
  {
    name: "app/files-to-lint",
    files: ["**/*.{ts,mts,tsx,vue}"],
  },
  {
    name: "app/ignores",
    ignores: ["dist/**", "public/docs/**", "**/*.d.ts", "src/api/openapi.types.ts", ...VENDORED],
  },
  pluginVue.configs["flat/recommended"],
  vueTsConfigs.recommended,
  {
    name: "app/auto-import-globals",
    languageOptions: { globals: autoImport.globals },
  },
  {
    name: "app/rules",
    rules: {
      // Form components edit fields of the object passed through v-model
      "vue/no-mutating-props": ["error", { shallowOnly: true }],
      "@typescript-eslint/no-explicit-any": "warn",
      "@typescript-eslint/no-unused-expressions": [
        "error",
        { allowTernary: true, allowShortCircuit: true },
      ],
      // Module augmentation such as vue-i18n's DefineLocaleMessage
      "@typescript-eslint/no-empty-object-type": [
        "error",
        { allowInterfaces: "with-single-extends" },
      ],
    },
  },
  {
    name: "app/pages",
    files: ["src/pages/**/*.vue"],
    rules: {
      // Page names come from file-based routing, e.g. index.vue and [id].vue
      "vue/multi-word-component-names": "off",
    },
  },
  {
    name: "app/imports",
    files: ["src/**/*.{ts,tsx,vue}"],
    rules: {
      "no-restricted-imports": ["error", { paths: [COMPOSABLES_BY_FILE] }],
    },
  },
  {
    name: "app/component-layers",
    files: ["src/pages/**/*.{ts,tsx,vue}", "src/components/**/*.{ts,tsx,vue}"],
    rules: {
      // A later config replaces the rule options of an earlier one, so the paths repeat here.
      "no-restricted-imports": ["error", { paths: [COMPOSABLES_BY_FILE], patterns: [UI_LAYER] }],
    },
  },
  {
    name: "app/page-building-blocks",
    files: ["src/pages/**/*.vue", "src/components/**/*.vue"],
    rules: {
      "vue/no-restricted-html-elements": ["error", ...PAGE_SKELETON_ELEMENTS],
      "vue/no-restricted-class": ["error", ...OFF_SCALE_CLASSES],
      "vue/no-restricted-static-attribute": ["error", STRIPED_TABLE],
      // Static styles belong in Tailwind classes; bound :style stays for computed sizes and positions.
      "vue/no-static-inline-styles": ["error", { allowBinding: true }],
    },
  },
  skipFormatting,
);
