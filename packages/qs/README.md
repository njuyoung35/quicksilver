# @njuyoung35/qs

Quicksilver PIM CLI and stdio MCP server.

```sh
npx -y @njuyoung35/qs help
npx -y @njuyoung35/qs mcp
```

Configure with `QS_URL`, `QS_TOKEN` and `QS_SPACE`, or `qs login`. See the
repository docs:

- [API](https://github.com/njuyoung35/quicksilver/blob/main/docs/api-v1.md)
- [CLI](https://github.com/njuyoung35/quicksilver/blob/main/docs/cli.md)
- [MCP](https://github.com/njuyoung35/quicksilver/blob/main/docs/mcp.md)

The package is self-contained and depends only on the MCP SDK, zod and
`edn-data`. It does not vendor the server.
