import type { VariantProps } from "class-variance-authority"
import { cva } from "class-variance-authority"

export { default as Button } from "./Button.vue"

// Console buttons: compact corners, no shadow, 30px / 26px from 768px up and 36px / 32px touch targets below,
// matching the Element Plus overrides in styles/index.scss.
export const buttonVariants = cva(
  "inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-sm border border-transparent font-medium transition-colors duration-200 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring disabled:pointer-events-none disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:size-4 [&_svg]:shrink-0",
  {
    variants: {
      variant: {
        "default": "bg-primary text-primary-foreground hover:bg-brand-hover",
        "destructive": "bg-destructive text-destructive-foreground hover:bg-destructive/90",
        "outline":
          "border-border bg-background text-text-secondary hover:border-primary/30 hover:bg-brand-soft hover:text-brand-link",
        "secondary": "bg-secondary text-secondary-foreground hover:bg-border",
        "ghost": "text-text-secondary hover:bg-accent hover:text-foreground",
        "link": "text-brand-link hover:underline",
        "link-destructive": "text-destructive hover:text-destructive/80",
      },
      size: {
        "default": "h-9 px-4 text-body md:h-7.5",
        "xs": "h-6 px-2 text-xs",
        "sm": "h-8 px-3 text-xs md:h-6.5",
        "lg": "h-10 px-6 text-body",
        "icon": "size-9 md:size-7.5",
        "icon-sm": "size-8 md:size-6.5",
        "icon-lg": "size-10",
      },
    },
    compoundVariants: [
      // Link actions sit inline with text: no control frame, no padding.
      { variant: ["link", "link-destructive"], class: "h-auto border-0 px-0 md:h-auto" },
    ],
    defaultVariants: {
      variant: "default",
      size: "default",
    },
  },
)

export type ButtonVariants = VariantProps<typeof buttonVariants>
