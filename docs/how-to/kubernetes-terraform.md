# Edit Kubernetes manifests and Terraform modules

Open the folder containing the files. Highlighting, basic inspections and native
completion work without a cluster or Terraform installation. Native checks run
on open and save. For checks as you type, set `"lintOnType": true` in
`.jetaprog/lint.json` and reopen the project.

## Kubernetes

In a YAML or JSON manifest, provide `apiVersion` and `kind` at the top level.
For example, open this Pod and type `im` on a new line aligned with `image`
after removing the existing image entry.

```yaml
apiVersion: v1
kind: Pod
metadata:
  name: demo
spec:
  containers:
    - name: web
      image: nginx:1.27
```

Completion offers `image` and `imagePullPolicy`. Already specified keys are
omitted. Replacing `containers` with `containrs` produces a diagnostic. Completing
the key preserves the existing list. The `yaml/manifest` inspection checks YAML
syntax and duplicate keys, then checks recognized resources for unknown fields,
missing required fields and incorrect types.

Each YAML document separated by `---` and each item in a Kubernetes `List`
gets its own schema. A served version of a `CustomResourceDefinition` in the
same stream or a saved sibling named `crds.yaml` supplies structural fields and
enum choices for matching resources. Save the resource again after changing the
sibling file to refresh diagnostics.
Secret and ConfigMap reference completion uses names in the same stream and
namespace. It leaves values private.

The offline catalog covers selected [Kubernetes v1.34.0 API groups](https://github.com/kubernetes/kubernetes/tree/v1.34.0/api/openapi-spec/v3).
A missing schema means the IDE cannot verify those fields. The IDE does not
contact a cluster, evaluate admission policies or render Helm templates.
Checks skip templated files under `templates/`, documents over one million
characters and YAML nesting deeper than 100 levels. The editor uses YAML
1.2 core scalar types. Quote ambiguous string values for portability.

## Terraform

Open `.tf` files to complete blocks, variables, locals, resources, data sources
and local module references. For example, declare `variable "region" { type = string }`
in `variables.tf`. In a sibling `main.tf`, type `var.re` in an expression to complete
`var.region`. In `dev.auto.tfvars`, typing `re` offers a `region` assignment.
Unsaved declarations take precedence over disk contents.

Native completion reads sibling `.tf` and `.tf.json` files, with a bounded scan.
A nested directory is a separate module. Explicit local module references
can also complete outputs from within the workspace. Generic `.hcl` files get
highlighting and structural checks. Terraform JSON variants retain JSON editing.
The `hcl/syntax` inspection checks delimiters, strings, block comments, heredocs
and missing expressions at the end of an assignment.

For provider-aware assistance, put [terraform-ls](https://github.com/hashicorp/terraform-ls)
on the IDE's `PATH` and open a trusted project. The **Terraform** plugin starts
a server for each open module on demand. Installed provider versions and module
initialization affect available suggestions. Disable the plugin in **Settings →
Plugins** to turn off module completion, the server and its validation command.

For a separate [CLI check](https://developer.hashicorp.com/terraform/cli/commands/validate),
install `terraform` on the IDE's `PATH` and save the module. With a Terraform file
active, run **Terraform: Validate Module** (`terraform.validate`) from the command
palette. The command runs `terraform validate -json` in that file's directory.
Diagnostics for local files appear in Problems. A module that uses external
providers or child modules may need initialization first. JetaProg never runs
`init`, `plan` or `apply` for you.
