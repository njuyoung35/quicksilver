---
author: deepseek
---
# Workbench bundle tooling

This bundle owns the product browser build and the independent lab build. There is no runtime UI mode: `workbench` and `lab` are separate bundles/artifacts.

```sh
cd bundles/qs-workbench
npm ci
npm run build:workbench  # product: public/index.html, public/js, public/ui-base.css, public/workbench.css
npm run build:lab        # lab: ../qs-lab/public/lab/js and lab styles
npm test                 # pure/model/design tests
npm run test:browser     # build both, verify artifact separation, run Playwright
npm run preview          # product static preview on 127.0.0.1:8765
npm run preview:lab      # lab static preview on 127.0.0.1:8766
```

The product server serves only the product artifact. The lab is not reachable from the product server and has no `?surface=lab` switch. The lab build is a dev bundle for Replicant/Zag experiments; it is not shipped as a product profile.

`npm run test:bundle` scans the product artifact for lab-only markers and verifies that the lab artifact still contains its expected fixtures. Generated `public/js` and `public/ui-base.css` remain untracked; authored `index.html` and `workbench.css` are tracked.
