#!/usr/bin/env node
/**
 * Ensures expo-modules-core CMake defines WORKLETS_STABLE_API_TARGET for
 * react-native-worklets 0.15.x during Android NDK builds.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

const cmakePath = path.join(
  __dirname,
  "..",
  "node_modules",
  "expo-modules-core",
  "android",
  "cmake",
  "worklets.cmake"
);

if (!fs.existsSync(cmakePath)) {
  process.exit(0);
}

const content = fs.readFileSync(cmakePath, "utf8");
if (content.includes("WORKLETS_STABLE_API_TARGET")) {
  process.exit(0);
}

const patched =
  content.trimEnd() +
  '\n\ntarget_compile_definitions(expo-modules-worklets PRIVATE WORKLETS_STABLE_API_TARGET="0.15.0")\n';

fs.writeFileSync(cmakePath, patched, "utf8");
console.log("[postinstall] Patched expo-modules-core worklets.cmake");
