package su.kidoz.jetaprog.build.dotnet

private val header = Regex("""Microsoft Visual Studio Solution File, Format Version \d+\.\d+""")
private val project = Regex("""Project\s*\(\s*"([^"]+)"\s*\)\s*=\s*"[^"]*"\s*,\s*"([^"]+)"\s*,\s*"([^"]+)"\s*""")
private val guid = Regex("""\{[\da-fA-F]{8}(?:-[\da-fA-F]{4}){3}-[\da-fA-F]{12}}""")
private val section = Regex("""(GlobalSection|ProjectSection)\s*\(([^)]+)\)\s*=\s*\S+""")
private val nested = Regex("""(\{[^}]+})\s*=\s*(\{[^}]+})""")

internal fun DotNetDocument.checkSolution() {
    val ids = mutableMapOf<String, Boolean>()
    val parents = mutableMapOf<String, Pair<String, Int>>()
    val blocks = ArrayDeque<Pair<String, Int>>()
    var inNesting = false
    var found = false
    var next = 0
    for (raw in text.splitToSequence('\n')) {
        val line = raw.trim { it.isWhitespace() || it == '\uFEFF' }
        val at = next + raw.indexOf(line)
        next += raw.length + 1
        if (line.isEmpty() || line.startsWith('#')) continue
        val group = section.matchEntire(line)
        when {
            !found -> {
                found = true
                if (!header.matches(line)) report(at, line.length, "Invalid solution header")
            }

            line == "Global" -> {
                blocks.addLast("Global" to at)
            }

            group != null -> {
                val kind = group.groupValues[1]
                if (blocks.lastOrNull()?.first != kind.removeSuffix("Section")) {
                    report(at, kind.length, "Misplaced $kind")
                }
                blocks.addLast(kind to at)
                inNesting = group.groupValues[2] == "NestedProjects"
            }

            line in endings -> {
                if (blocks.lastOrNull()?.first == line.removePrefix("End")) {
                    blocks.removeLast()
                } else {
                    report(at, line.length, "Unexpected $line")
                }
                inNesting = false
            }

            inNesting -> {
                val pair = nested.matchEntire(line)
                if (pair == null) {
                    report(at, line.length, "Invalid NestedProjects mapping")
                } else {
                    val child = pair.groupValues[1].lowercase()
                    if (parents.put(child, pair.groupValues[2].lowercase() to at) != null) {
                        report(at, line.length, "Duplicate parent mapping")
                    }
                }
            }

            line.startsWith("Project(") || line.startsWith("Project (") -> {
                blocks.addLast("Project" to at)
                val match = project.matchEntire(line)
                if (match == null) {
                    report(at, line.length, "Malformed Project record")
                    continue
                }
                val (type, path, id) = match.destructured
                for (index in listOf(1, 3)) {
                    val part = requireNotNull(match.groups[index])
                    if (!guid.matches(part.value)) report(at + part.range.first, part.value.length, "Invalid GUID")
                }
                val folder = type.equals(SOLUTION_FOLDER, true)
                if (ids.put(id.lowercase(), folder) != null) {
                    report(at + requireNotNull(match.groups[3]).range.first, id.length, "Duplicate project GUID")
                }
                if (!folder) reference(path, at + requireNotNull(match.groups[2]).range.first)
            }
        }
    }
    if (!found) report(0, 1, "Missing solution header")
    for ((name, at) in blocks) report(at, name.length, "Missing End$name", true)
    val visited = mutableSetOf<String>()
    for ((child, mapping) in parents) {
        val (parent, at) = mapping
        if (child !in ids || ids[parent] != true) report(at, child.length, "Invalid solution folder reference")
        val chain = mutableSetOf<String>()
        var current = child
        while (current !in visited && current in parents) {
            if (!chain.add(current)) {
                report(at, child.length, "Circular solution folder nesting")
                break
            }
            current = parents.getValue(current).first
        }
        visited.addAll(chain)
    }
}

private val endings = setOf("EndGlobal", "EndProject", "EndGlobalSection", "EndProjectSection")
