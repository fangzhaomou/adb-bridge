export default {
  name: "adb-bridge-updates",
  main: "./worker.js",
  compatibility_date: "2026-12-25",
  observability: {
    enabled: true,
    traces: {
      enabled: true,
    },
  },
  r2_buckets: [
    {
      binding: "RELEASES",
      bucket_name: "adb-bridge-releases",
    },
  ],
  routes: [
    {
      pattern: "adbbridge.update.573105.xyz",
      custom_domain: true,
    },
  ],
};
