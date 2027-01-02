# Contributor guidance

Read [STATUS.md](STATUS.md), [product scope](docs/product.md) and the [architecture](docs/architecture.md) before changing the project. Keep each change small enough to demonstrate with a synthetic example.

## Project rules

- Read [DESIGN.md](DESIGN.md) before changing any interface. Its layout, money, accessibility and privacy rules apply to both Android and web. Run the shared color and contrast checks, review light and dark synthetic screenshots, and update the design document and affected baselines together. Keep third-party reference captures private.
- Reuse existing tools and documented APIs first. Check upstream licences and keep notices. Record decisions and evidence for any custom component.
- Delegate distinct tasks when doing so improves speed or quality. Use the least expensive model and lowest reasoning effort that reliably fits each task. Keep context short, avoid duplicate investigation and reserve stronger models for difficult decisions or failed checks. The lead reviews results.
- This is a public repository. Keep real financial information, personal settings, credentials, private notes, raw alerts, statement exports and backups out of the entire Git history. Review staged files and use synthetic data for tests, screenshots and demonstrations.
- Require explicit user action to grant Android notification access or connect an account. Restrict notification processing to the selected sources. Keep services private. No new costs, public service exposure or destructive changes without approval.
- Respect the AI request boundary in the architecture. Never send logs, notes, amounts, bank identifiers, raw alerts or financial history for categorisation.
- Work on finance only. Do not modify unrelated projects, automations, calendars or accounts.
- Distinguish proposals, tested behaviour and remaining device checks. Keep progress and next steps short in STATUS.md. Record exact checks run and any limitations before handing off.
