import type { ObjectDirective } from "vue";
import { useMediaQuery } from "@vueuse/core";

export function useTableDensity() {
  return {
    compactActions: useMediaQuery("(width < 1280px)"),
    compactColumns: useMediaQuery("(768px <= width < 1100px)"),
  };
}

export function tableColumnKey(classes: Iterable<string>) {
  return Array.from(classes).find((name) => /^\S+-table_\d+_column_\d+$/.test(name));
}

const headerSelector =
  ":scope > :is(.ep-table__inner-wrapper,.el-table__inner-wrapper) > :is(.ep-table__header-wrapper,.el-table__header-wrapper) th";
const rowSelector =
  ":scope > :is(.ep-table__inner-wrapper,.el-table__inner-wrapper) > :is(.ep-table__body-wrapper,.el-table__body-wrapper) > :is(.ep-scrollbar,.el-scrollbar) > :is(.ep-scrollbar__wrap,.el-scrollbar__wrap) > :is(.ep-scrollbar__view,.el-scrollbar__view) > table > tbody > tr";

function labelRows(table: HTMLElement) {
  const labels = new Map<string, string>();
  table.querySelectorAll<HTMLTableCellElement>(headerSelector).forEach((header) => {
    const key = tableColumnKey(header.classList);
    if (key) labels.set(key, header.querySelector(".cell")?.textContent?.trim() ?? "");
  });
  table.querySelectorAll<HTMLTableRowElement>(rowSelector).forEach((row) => {
    for (const cell of row.cells) {
      const key = tableColumnKey(cell.classList);
      const label = key ? labels.get(key) : undefined;
      if (label) cell.dataset.columnLabel = label;
      else delete cell.dataset.columnLabel;
    }
  });
}

const cleanups = new WeakMap<HTMLElement, () => void>();

export const responsiveTable: ObjectDirective<HTMLElement> = {
  mounted(shell) {
    const root = shell.ownerDocument.body;
    const phone = window.matchMedia("(width < 768px)");
    const selector = ".console-responsive-table";
    const observer = new MutationObserver((changes) => {
      const tables = new Set<HTMLElement>();
      for (const change of changes) {
        const element =
          change.target instanceof Element ? change.target : change.target.parentElement;
        const existing = element?.closest<HTMLElement>(selector);
        if (existing) tables.add(existing);
        for (const node of change.addedNodes) {
          if (!(node instanceof HTMLElement)) continue;
          if (node.matches(selector)) tables.add(node);
          node.querySelectorAll<HTMLElement>(selector).forEach((table) => tables.add(table));
        }
      }
      tables.forEach(labelRows);
    });
    const refresh = () => {
      observer.disconnect();
      if (!phone.matches) return;
      root.querySelectorAll<HTMLElement>(selector).forEach(labelRows);
      observer.observe(root, { childList: true, characterData: true, subtree: true });
    };
    phone.addEventListener("change", refresh);
    refresh();
    cleanups.set(shell, () => {
      phone.removeEventListener("change", refresh);
      observer.disconnect();
    });
  },
  unmounted(table) {
    cleanups.get(table)?.();
    cleanups.delete(table);
  },
};
