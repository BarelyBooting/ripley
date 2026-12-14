// Read-only Gradle init script: dumps the resolved dependency graph of every resolvable configuration of
// every project to a JSON file. It applies no plugin and changes no build input. Use:
//   ./gradlew -I tools/supply-chain/dump-deps.init.gradle.kts supplyChainDump -PsupplyChainOut=<file.json> [-PsupplyChainFiles=true] --offline
// The task is registered only when this script is passed with -I, so the release build never carries it.
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

gradle.rootProject {
    tasks.register("supplyChainDump") {
        notCompatibleWithConfigurationCache("dumps the live resolution graph")
        doLast {
            val sb = StringBuilder()
            sb.append("{\"configurations\":[\n")
            var firstCfg = true
            val seenCfg = mutableSetOf<String>()
            allprojects.forEach { p ->
                p.configurations.filter { it.isCanBeResolved }.sortedBy { it.name }.forEach { cfg ->
                    val key = p.path + ":" + cfg.name
                    if (!seenCfg.add(key)) return@forEach
                    val comps = sortedSetOf<String>()
                    val direct = sortedSetOf<String>()
                    val files = sortedSetOf<String>()
                    var err: String? = null
                    try {
                        val root = cfg.incoming.resolutionResult.root
                        root.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { d ->
                            val id = d.selected.id
                            if (id is ModuleComponentIdentifier) direct.add("${id.group}:${id.module}:${id.version}")
                        }
                        cfg.incoming.resolutionResult.allComponents.forEach { c ->
                            val id = c.id
                            if (id is ModuleComponentIdentifier) comps.add("${id.group}:${id.module}:${id.version}")
                        }
                        if (findProperty("supplyChainFiles") == "true") {
                            // Forces the artifact files (and so their verification) to be fetched; raw artifacts, no transforms.
                            cfg.incoming.artifactView { isLenient = true }.artifacts.artifacts.forEach { a ->
                                val id = a.id.componentIdentifier
                                if (id is ModuleComponentIdentifier)
                                    files.add("${id.group}:${id.module}:${id.version}|${a.file.name}|${a.file.absolutePath.replace("\\", "/")}")
                            }
                        }
                    } catch (e: Exception) {
                        err = (e.message ?: e.toString()).lineSequence().first().replace("\"", "'")
                    }
                    if (!firstCfg) sb.append(",\n")
                    firstCfg = false
                    sb.append("{\"project\":\"${p.path}\",\"name\":\"${cfg.name}\",")
                    if (err != null) sb.append("\"error\":\"$err\",")
                    sb.append("\"direct\":[").append(direct.joinToString(",") { "\"$it\"" }).append("],")
                    sb.append("\"files\":[").append(files.joinToString(",") { "\"$it\"" }).append("],")
                    sb.append("\"components\":[").append(comps.joinToString(",") { "\"$it\"" }).append("]}")
                }
            }
            sb.append("\n]}\n")
            val out = (findProperty("supplyChainOut") as String?) ?: "supply-chain-deps.json"
            java.io.File(out).writeText(sb.toString())
            println("supplyChainDump wrote $out")
        }
    }
}
