import pluginVue from "eslint-plugin-vue";
import { defineConfigWithVueTs, vueTsConfigs } from "@vue/eslint-config-typescript";
import skipFormatting from "@vue/eslint-config-prettier/skip-formatting";
import autoImport from "./.eslintrc-auto-import.json" with { type: "json" };

// shadcn-vue / AI Elements sources keep the CLI's code style; they and generated files are not linted.
const VENDORED = ["src/components/ui/**", "src/components/ai-elements/**"];

const COMPOSABLES_BY_FILE = {
  name: "~/composables",
  message: "Import composables from their own file, e.g. ~/composables/datetime.",
};

// Page content is composed from components/common blocks; see design-system.md §6.6.
const PAGE_SKELETON_ELEMENTS = [
  {
    element: [
      "ElSelect",
      "el-select",
      "ElOption",
      "el-option",
      "ElOptionGroup",
      "el-option-group",
      "ElInput",
      "el-input",
      "ElInputNumber",
      "el-input-number",
      "ElInputTag",
      "el-input-tag",
      "ElSwitch",
      "el-switch",
      "ElCheckbox",
      "el-checkbox",
      "ElRadioGroup",
      "el-radio-group",
      "ElRadioButton",
      "el-radio-button",
    ],
    message: "Use Select, SearchSelect or the matching shared field from components/ui.",
  },
  {
    element: ["ElAlert", "el-alert", "ElTag", "el-tag", "ElIcon", "el-icon"],
    message: "Use StatusBadge, inline feedback and Lucide icons directly.",
  },
  {
    element: ["ElButton", "el-button", "ElEmpty", "el-empty", "ElSkeleton", "el-skeleton"],
    message: "Use the shared Button, Empty and Skeleton from components/ui.",
  },
  {
    element: [
      "el-dialog",
      "ElDialog",
      "el-drawer",
      "ElDrawer",
      "el-popover",
      "ElPopover",
      "el-dropdown",
      "ElDropdown",
      "el-tooltip",
      "ElTooltip",
    ],
    message: "Use the shared Dialog, Sheet, Popover, Tooltip or DropdownMenu from components/ui.",
  },
  {
    element: ["el-tabs", "ElTabs", "el-tab-pane", "ElTabPane"],
    message: "Use SectionNav for route sections or SegmentedTabs for local views.",
  },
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
  "console-card-grid",
  "console-card-grid--stretch",
  // Use text-body (14px), text-xs (12px) or another Tailwind font size.
  "/(^|:)!?text-\\[\\d+(\\.\\d+)?(px|rem)\\]!?$/",
  // rounded-xl maps to --radius-card (12px); larger steps and literal radii are off the pill/card/panel scale.
  "/(^|:)!?rounded(-[a-z]{1,2})?-([2-4]xl|\\[\\d+(\\.\\d+)?(px|rem)\\])!?$/",
];
const STRIPED_TABLE = {
  key: "stripe",
  element: "/^(el-table|ElTable)$/",
  message: "Tables use flat rows with 1px dividers; do not stripe them.",
};

const metadataSeparator = String.raw`/(^|\s)·(\s|$)|\s•\s/`;
const separatorMessage = "Group metadata in separate fields or use a localized sentence.";
const separatedText = {
  selector: `Literal[value=${metadataSeparator}], TemplateElement[value.cooked=${metadataSeparator}]`,
  message: separatorMessage,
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
      "no-restricted-imports": [
        "error",
        {
          paths: [
            COMPOSABLES_BY_FILE,
            {
              name: "element-plus",
              importNames: ["ElMessageBox", "ElMessage"],
              message: "Use confirm() from ~/composables/confirm or toast from vue-sonner.",
            },
          ],
        },
      ],
    },
  },
  {
    name: "app/display-text",
    files: ["src/**/*.{ts,tsx,vue}"],
    ignores: ["**/__tests__/**", "**/*.test.ts"],
    rules: {
      "no-restricted-syntax": ["error", separatedText],
    },
  },
  {
    name: "app/page-building-blocks",
    files: ["src/pages/**/*.vue", "src/components/**/*.vue"],
    rules: {
      "vue/no-restricted-syntax": [
        "error",
        separatedText,
        {
          selector: `VText[value=${metadataSeparator}], VLiteral[value=${metadataSeparator}]`,
          message: separatorMessage,
        },
      ],
      "vue/no-restricted-html-elements": ["error", ...PAGE_SKELETON_ELEMENTS],
      "vue/no-restricted-class": ["error", ...OFF_SCALE_CLASSES],
      "vue/no-restricted-static-attribute": ["error", STRIPED_TABLE],
      // Static styles belong in Tailwind classes; bound :style stays for computed sizes and positions.
      "vue/no-static-inline-styles": ["error", { allowBinding: true }],
    },
  },
  {
    name: "app/resource-cards",
    files: ["src/components/{datasource,subject,mcp-service}/**/*.vue"],
    rules: {
      "vue/no-restricted-class": ["error", ...OFF_SCALE_CLASSES, "resource-card"],
    },
  },
  {
    name: "app/workspace-sections",
    files: ["src/pages/{people,settings}/**/*.vue", "src/pages/{subjects,mcp-services}/*/**/*.vue"],
    rules: {
      "vue/no-restricted-html-elements": [
        "error",
        ...PAGE_SKELETON_ELEMENTS,
        {
          element: [
            "WorkspaceShell",
            "workspace-shell",
            "SectionWorkspace",
            "section-workspace",
            "ListPageShell",
            "list-page-shell",
            "DetailPageShell",
            "detail-page-shell",
            "SectionNav",
            "section-nav",
            "EditorPageShell",
            "editor-page-shell",
          ],
          message:
            "The parent route owns the page and navigation. Use PageSection or DataTableShell for section content.",
        },
      ],
      "vue/no-restricted-class": [
        "error",
        ...OFF_SCALE_CLASSES,
        "table-page",
        "workspace-page",
        "section-layout",
        "section-tabs",
        "section-tab",
      ],
    },
  },
  skipFormatting,
);
