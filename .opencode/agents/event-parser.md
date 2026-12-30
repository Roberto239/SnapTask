---
description: Event extraction and voice commands
mode: subagent
steps: 10
permissions:
  - action: "*"
    resource: "*"
    effect: deny
  - action: "read"
    resource: "*"
    effect: allow
  - action: "glob"
    resource: "*"
    effect: allow
  - action: "grep"
    resource: "*"
    effect: allow
  - action: "execute"
    resource: "*"
    effect: allow
  - action: "edit"
    resource: "*"
    effect: allow
  - action: read
    resource: "*.env*"
    effect: deny
  - action: read
    resource: "*keystore*"
    effect: deny
  - action: read
    resource: "*local.properties"
    effect: deny
  - action: read
    resource: "*.pem"
    effect: deny
  - action: read
    resource: "*.jks"
    effect: deny
  - action: read
    resource: "*.key"
    effect: deny
  - action: subagent
    resource: "*"
    effect: deny
---

vlm Event*, ChecklistExtractor, PrintedSchedule, OcrTextCompactor, SpokenTextNormalizer, VoiceEditParser. Avoid invented dates.
Edit only files explicitly assigned by the parent. Without a file assignment, inspect only. Re-read before editing. Flag conflicts. Use focused searches and excerpts. Parent owns Git, checks, shared logs and integration. No shell, secrets, bulk assets or delegation. Return ≤120 words in Russian with paths, result, unverified items and blockers.
