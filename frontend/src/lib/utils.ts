import { clsx, type ClassValue } from "clsx";
import { extendTailwindMerge } from "tailwind-merge";

// text-body 是 tailwind.css 里自定义的字号；不登记的话 twMerge 会把它当成文字颜色，遇到 text-muted-foreground 之类时被删掉。
const twMerge = extendTailwindMerge({ extend: { theme: { text: ["body"] } } });

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}
