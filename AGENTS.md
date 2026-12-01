# ClassQuiz frontend

React + Vite + Tailwind CSS project.

## Development

Use Node.js 22.12+ and pnpm 10+. Run `pnpm install` once, then `pnpm dev` to start the local Vite server. The production bundle is built with `pnpm build` and written to `dist/`.

## Project structure

- `src/main.tsx` mounts the app and imports the global stylesheet.
- `src/App.tsx` contains the design-system showcase route.
- `src/index.css` is the global CSS and Tailwind CSS v4 entrypoint.
- `index.html` is the document shell.
- `package.json` contains dependencies and scripts; `pnpm-lock.yaml` records the locked dependency tree.
- `vite.config.ts` configures Vite, React, and Tailwind CSS.

## Styling

Tailwind CSS v4 is configured through `@tailwindcss/vite`. Use Tailwind utility classes in JSX and put global styles and theme customization in `src/index.css`. Keep CSS `@import` statements first. Put global element styles inside `@layer base` so Tailwind utilities can override them.

## Code quality

- Use double quotes for strings containing apostrophes, or escape apostrophes in single-quoted strings.
- Ensure JSX tags are closed and braces are balanced.
- Export components as default exports.
