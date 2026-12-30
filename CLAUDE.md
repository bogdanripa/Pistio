# Pistio

Read these before designing or building any feature:

- `docs/product-principles.md`: what Pistio stands for: eleven keywords (Together, Aware, Effortless, Respectful, Calm, Private, Contagious, Honest, Self-improving, Snappy, Offline-first). Every feature passes its "How we decide" checks.
- `docs/design-system.md`: how Pistio looks and feels. Any UI change passes its UI/UX review checklist (both platforms, light + dark, smallest phone) before it ships.

Every version bump adds its entry on top of `CHANGELOG.md`, in the same pull request, in words a skier understands. The checks fail without it, and the website's "What's new" page is made from it.

Never release a build without a UI review of each screen it touches: `docs/design-system.md`, "Before a release".
