import fs from "node:fs";
import path from "node:path";

// Only these reviewed documents are part of the public static shell. Adding a
// file to docs/knowledge must be an explicit public-release decision.
export const PUBLIC_KNOWLEDGE_FILES = Object.freeze(["planning.edn"]);

export function publicKnowledgeAllowed(name) {
  return PUBLIC_KNOWLEDGE_FILES.includes(name);
}

export function copyPublicKnowledge(projectRoot, destination) {
  const source = path.resolve(projectRoot, "../../docs/knowledge");
  fs.mkdirSync(destination, { recursive: true });
  for (const name of PUBLIC_KNOWLEDGE_FILES) {
    const from = path.join(source, name);
    if (!fs.existsSync(from)) {
      throw new Error(`Expected docs/knowledge/${name} was not found.`);
    }
    fs.copyFileSync(from, path.join(destination, name));
  }
}
