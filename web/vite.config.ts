import { defineConfig } from "vite";

export default defineConfig({
  server: {
    // `npm run dev` serves the UI; the API comes from a locally running app.
    proxy: { "/api": "http://localhost:8080" },
  },
});
