import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";

const workbenchRoot = path.resolve(__dirname, "../../..");

describe("PDF.js worker asset", () => {
  it("exists in public/pdf.worker.min.mjs and is wired into dev and build scripts", () => {
    const publicWorker = path.join(workbenchRoot, "public", "pdf.worker.min.mjs");
    expect(fs.existsSync(publicWorker)).toBe(true);
    expect(fs.statSync(publicWorker).size).toBeGreaterThan(0);

    const pkg = JSON.parse(
      fs.readFileSync(path.join(workbenchRoot, "package.json"), "utf8"),
    ) as { scripts: Record<string, string> };
    expect(pkg.scripts.dev).toContain("copy:pdf-worker");
    expect(pkg.scripts.build).toContain("copy:pdf-worker");
  });
});
