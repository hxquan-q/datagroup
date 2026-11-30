import type { InjectionKey, ShallowRef } from "vue";
import type { RouteLocationRaw } from "vue-router";

export interface WorkspaceBreadcrumb {
  label: string;
  to?: RouteLocationRaw;
}

export const workspaceBreadcrumbs: InjectionKey<ShallowRef<WorkspaceBreadcrumb[]>> =
  Symbol("workspaceBreadcrumbs");
