import type { VariantProps } from "class-variance-authority"
import { cva } from "class-variance-authority"

export { default as Sheet } from "./Sheet.vue"
export { default as SheetClose } from "./SheetClose.vue"
export { default as SheetContent } from "./SheetContent.vue"
export { default as SheetDescription } from "./SheetDescription.vue"
export { default as SheetFooter } from "./SheetFooter.vue"
export { default as SheetHeader } from "./SheetHeader.vue"
export { default as SheetTitle } from "./SheetTitle.vue"
export { default as SheetTrigger } from "./SheetTrigger.vue"

// Right: detail drawers (720px); left: the mobile navigation (320px).
export const sheetVariants = cva(
  "fixed inset-y-0 flex h-full flex-col gap-4 bg-background shadow-(--shadow-overlay) outline-none",
  {
    variants: {
      side: {
        right: "right-0 w-[min(720px,100vw)] border-l border-border",
        left: "left-0 w-[min(320px,88vw)] border-r border-border",
      },
    },
    defaultVariants: {
      side: "right",
    },
  },
)

export type SheetVariants = VariantProps<typeof sheetVariants>
