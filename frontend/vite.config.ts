import path from "node:path";
import fs from "node:fs";
import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import AutoImport from "unplugin-auto-import/vite";
import Components from "unplugin-vue-components/vite";
import VueRouter from "vue-router/vite";
import tailwindcss from "@tailwindcss/vite";
import { ElementPlusResolver } from "unplugin-vue-components/resolvers";

const pkg = JSON.parse(
  fs.readFileSync(new URL("./package.json", import.meta.url), "utf-8")
);

// https://vite.dev/config/
export default defineConfig({
  define: {
    __APP_VERSION__: JSON.stringify(process.env.VITE_APP_VERSION || pkg.version),
  },
  build: {
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [
            { name: "chart-renderer", test: /node_modules[\\/]zrender[\\/]/ },
          ],
        },
      },
    },
  },
  server: {
    allowedHosts: ['.trycloudflare.com', '.preview.devinapps.com'],
    warmup: {
      clientFiles: [
        "./src/pages/**/*.vue",
        "./src/components/**/*.vue",
      ],
    },
    proxy: {
      "/docs": {
        target: "http://localhost:5174",
        changeOrigin: true,
      },
      "/v1": {
        target: "http://localhost:8085",
        changeOrigin: true,
      },
      "/api": {
        target: "http://localhost:8085",
        rewrite: (path) => path.replace(/^\/api/, '')
      },
    },
  },

  resolve: {
    alias: {
      "~/": `${path.resolve(__dirname, "src")}/`,
    },
  },

  css: {
    preprocessorOptions: {
      scss: {
        additionalData: `@use "~/styles/element/index.scss" as *;`,
      },
    },
  },

  plugins: [
    vue(),

    // https://github.com/posva/unplugin-vue-router
    VueRouter({
      extensions: [".vue", ".md"],
      dts: "src/route-map.d.ts",
    }),

    AutoImport({
      imports: ["vue", "vue-router"],
      dts: "src/auto-imports.d.ts",
      // Globals file consumed by eslint.config.js
      eslintrc: {
        enabled: true,
        filepath: "./.eslintrc-auto-import.json",
        globalsPropValue: true,
      },
      resolvers: [ElementPlusResolver()],
    }),

    Components({
      dts: "src/components.d.ts",
      dirs: ["src/components"],
      // Vendored shadcn-vue / AI Elements components are imported explicitly
      globsExclude: ["src/components/ui/**", "src/components/ai-elements/**"],
      extensions: ["vue", "tsx", "md"],
      // allow auto import and register components used in markdown
      include: [/\.vue$/, /\.vue\?vue/, /\.md$/],
      deep: true,
      resolvers: [
        // Element Plus components and their sass styles on demand
        ElementPlusResolver({
          importStyle: "sass",
          directives: true,
        }),
      ],
    }),

    tailwindcss(),
  ],
});
