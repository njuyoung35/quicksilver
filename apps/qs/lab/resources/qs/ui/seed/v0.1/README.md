# QuickSilver declarative seed v0.1

Curated EDN proposal, not a generated or runtime-tested Zag catalog. No runtime source code is included. The previous architecture report is the basis; additional taxonomy and sample values are proposed. All referenced handler/provider/template IDs not defined here are explicit extension points. Do not interpret them as existing code.

## Files
- components.edn: component catalog, selected public Zag bindings and two template examples
- workbench.edn: topology, layout, resource/editor and widget instances
- state.edn: dimension definitions, field authority and initial desired state
- capabilities.edn: typed operation contracts and capability groups
- contributions.edn: extension points and contextual expressions
- commands.edn: command definitions, bindings and control protocol examples
- tokens.edn: typed design-token IR, placeholders, references, constraints, candidate source mappings
- recipes.edn: slot styles and state conditions
- design-sources.edn: source catalog, candidate extraction pipeline and algorithm registry

## Decisions
* Registry definitions, declared topology, desired state and observations are separate. A field has one committed writer. Splitter may hold transient drag state until commit. A controlled field is changed through application authority rather than a direct machine mutation.
* Commands bind user intent to operations; operations resolve through the target adapter or a pure domain reducer. Effects are execution requests; events are observations. Action vectors are shorthand for requests. Goals are future extensions.
* Example IDs, sizes, bindings and style roles are provisional. No full machine extraction, EDN interpreter, CSS compiler, browser integration, or contrast validation has been performed. Machine API and selectors must be checked against the installed package version; part templates, callbacks and collections require implementations. Source mappings do not guarantee aesthetic or accessibility quality.
* To implement: resolve references and validate with Malli; load definitions; derive machine instances from topology; bind controlled fields; implement effect handlers; compile Hiccup and tokens; test browser lifecycle.

## Sources and import candidates
- Zag docs: https://zagjs.com/components/ (tree-view, tabs, splitter, collapsible, combobox)
- Replicant data events: https://replicant.fun/event-handlers/
- re-frame effects: https://day8.github.io/re-frame/Effects/
- VS Code contribution points: https://code.visualstudio.com/api/references/contribution-points
- VS Code theme colors: https://code.visualstudio.com/api/references/theme-color
- DTCG Format: https://www.designtokens.org/tr/2025.10/format/
- DTCG Resolver: https://www.w3.org/community/reports/design-tokens/CG-FINAL-resolver-20251028/
- Panda slot recipes: https://panda-css.com/docs/recipes/slot-recipes
- Radix colors: https://github.com/radix-ui/colors
- Open Props: https://open-props.style/
- Leonardo: https://github.com/adobe/leonardo
- Material Color Utilities: https://github.com/material-foundation/material-color-utilities
- Color.js: https://colorjs.io/docs/gamut-mapping.html
- Utopia: https://utopia.fyi/
- Style Dictionary: https://github.com/style-dictionary/style-dictionary
