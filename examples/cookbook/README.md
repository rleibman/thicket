# The cookbook

The recipes the documentation site shows (`site/_docs/cookbook`), and their tests. A page shows what is between `// show`
and `// end` in a file here, so what a reader copies is what the tests ran.

```bash
sbt --error cookbook/testFull   # use every recipe as a person would
sbt --error site/docsSite       # build the site, and compile the samples in its other pages
```

To add one: a file in `src/main`, a test in `RecipesSpec`, a page with `{{show TheFile.scala}}`, and a line in
`site/sidebar.yml` and in the cookbook's `index.md`.
