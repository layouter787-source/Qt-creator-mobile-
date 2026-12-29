package com.amatchstudio.code.iui

enum class DiagramShape { BOX, ROUND, DECISION, STORE, START }

data class DiagramNode(val id: String, val label: String, val shape: DiagramShape = DiagramShape.BOX, val color: String? = null)

data class DiagramEdge(val from: String, val to: String, val label: String = "", val dashed: Boolean = false, val arrow: Boolean = true)

/** Fluxo (caixas ligadas) ou sequência (mensagens entre participantes, pela ordem). */
data class Diagram(val nodes: List<DiagramNode>, val edges: List<DiagramEdge>, val sideways: Boolean = false, val sequence: Boolean = false) {
    companion object {
        const val MAX_NODES = 60
        const val MAX_EDGES = 120

        /** A partir dos atributos de `<diagram nodes={…} edges={…}/>`. */
        fun of(nodes: List<*>, edges: List<*>, sideways: Boolean): Diagram? {
            val known = LinkedHashMap<String, DiagramNode>()
            nodes.forEach { item ->
                val node = when (item) {
                    is Map<*, *> -> {
                        val id = Evaluator.display(item["id"] ?: item["label"])
                        DiagramNode(id, Evaluator.display(item["label"] ?: item["id"]), shape(item["shape"] ?: item["kind"]), item["color"] as? String)
                    }
                    else -> Evaluator.display(item).let { DiagramNode(it, it) }
                }
                if (node.id.isNotBlank() && known.size < MAX_NODES) known[node.id] = node
            }
            val links = edges.mapNotNull { item ->
                val (from, to, label) = when (item) {
                    is Map<*, *> -> Triple(item["from"], item["to"], item["label"])
                    is List<*> -> Triple(item.getOrNull(0), item.getOrNull(1), item.getOrNull(2))
                    else -> return@mapNotNull null
                }
                if (from == null || to == null) return@mapNotNull null
                DiagramEdge(Evaluator.display(from), Evaluator.display(to), if (label == null) "" else Evaluator.display(label), (item as? Map<*, *>)?.get("dashed") == true)
            }.take(MAX_EDGES)
            links.forEach { edge -> listOf(edge.from, edge.to).forEach { if (known.size < MAX_NODES) known.getOrPut(it) { DiagramNode(it, it) } } }
            return Diagram(known.values.toList(), links.filter { it.from in known && it.to in known }, sideways).takeIf { it.nodes.isNotEmpty() }
        }

        private fun shape(value: Any?) = when (value) {
            "round" -> DiagramShape.ROUND
            "decision", "diamond" -> DiagramShape.DECISION
            "store", "database" -> DiagramShape.STORE
            "start", "end" -> DiagramShape.START
            else -> DiagramShape.BOX
        }

        /** Lê a parte do Mermaid que os modelos mais escrevem. O que não for fluxo, estados ou sequência devolve null. */
        fun mermaid(source: String): Diagram? {
            val lines = source.lines().flatMap { line -> if (Regex("^\\s*(graph|flowchart)\\b[^;]*;").containsMatchIn(line)) line.split(';', limit = 2) else listOf(line) }.map { it.substringBefore("%%").trim() }.filter { it.isNotEmpty() }
            val head = lines.firstOrNull { !it.startsWith("---") && !it.startsWith("title") } ?: return null
            val body = lines.drop(lines.indexOf(head) + 1)
            val kind = head.substringBefore(' ').trimEnd(';')
            return when {
                kind == "graph" || kind == "flowchart" -> Flow().read(body.flatMap { it.split(';') }, head.substringAfter(' ', "TD").trim().trimEnd(';').uppercase() in setOf("LR", "RL"))
                kind.startsWith("stateDiagram") -> states(body)
                kind == "sequenceDiagram" -> sequence(body)
                else -> null
            }?.takeIf { it.nodes.isNotEmpty() }
        }

        private fun clean(label: String) = label.trim().trim('"').replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace("&quot;", "\"").replace("&amp;", "&").replace("**", "").trim()

        private fun states(lines: List<String>): Diagram {
            val nodes = LinkedHashMap<String, DiagramNode>()
            val edges = ArrayList<DiagramEdge>()
            fun node(id: String, end: Boolean): String {
                val key = if (id == "[*]") (if (end) "[fim]" else "[início]") else id
                if (nodes.size < MAX_NODES) nodes.getOrPut(key) { DiagramNode(key, if (id == "[*]") "" else id, if (id == "[*]") DiagramShape.START else DiagramShape.ROUND) }
                return key
            }
            lines.forEach { line ->
                val move = Regex("^(\\[\\*]|[\\w.-]+)\\s*-->\\s*(\\[\\*]|[\\w.-]+)\\s*(?::\\s*(.*))?$").matchEntire(line)
                val named = Regex("^state\\s+\"(.+?)\"\\s+as\\s+([\\w.-]+).*$").matchEntire(line) ?: Regex("^([\\w.-]+)\\s*:\\s*(.+)$").matchEntire(line)?.takeIf { move == null }
                if (move != null) edges += DiagramEdge(node(move.groupValues[1], false), node(move.groupValues[2], true), clean(move.groupValues[3]))
                else if (named != null) {
                    val (id, label) = if (line.startsWith("state ")) named.groupValues[2] to named.groupValues[1] else named.groupValues[1] to named.groupValues[2]
                    node(id, false); nodes[id]?.let { nodes[id] = it.copy(label = clean(label)) }
                }
            }
            return Diagram(nodes.values.toList(), edges.filter { it.from in nodes && it.to in nodes }.take(MAX_EDGES))
        }

        private fun sequence(lines: List<String>): Diagram {
            val nodes = LinkedHashMap<String, DiagramNode>()
            val edges = ArrayList<DiagramEdge>()
            fun node(id: String, label: String = id) { if (nodes.size < 12) nodes.getOrPut(id) { DiagramNode(id, clean(label)) } }
            lines.forEach { line ->
                Regex("^(?:create\\s+)?(?:participant|actor)\\s+(.+?)(?:\\s+as\\s+(.+))?$").matchEntire(line)?.let { node(it.groupValues[1], it.groupValues[2].ifBlank { it.groupValues[1] }); return@forEach }
                Regex("^(.+?)\\s*(--?>>?|--?[x)])\\s*[+-]?\\s*(.+?)\\s*:\\s*(.*)$").matchEntire(line)?.let {
                    val (from, arrow, to, label) = it.destructured
                    node(from); node(to)
                    edges += DiagramEdge(from, to, clean(label), dashed = arrow.startsWith("--"))
                }
            }
            return Diagram(nodes.values.toList(), edges.filter { it.from in nodes && it.to in nodes }.take(MAX_EDGES), sequence = true)
        }
    }

    private class Flow {
        private val nodes = LinkedHashMap<String, DiagramNode>()
        private val edges = ArrayList<DiagramEdge>()
        private val name = Regex("[\\p{L}\\p{N}_]+(?:[.-][\\p{L}\\p{N}_]+)*")
        private val shapes = listOf("([" to "])", "[[" to "]]", "[(" to ")]", "((" to "))", "{{" to "}}", "[/" to "/]", "[\\" to "\\]", "[" to "]", "(" to ")", "{" to "}", ">" to "]")
        private val link = Regex("^\\s*(?:<)?(-->|---|==>|===|-\\.+->|-\\.+-|--[ox]|~~~|--+>|==+>)(?:\\|([^|]*)\\|)?\\s*")
        private val labelled = Regex("^\\s*(?:--|==|-\\.)\\s*([^|>]+?)\\s*(-->|---|==>|\\.+->|--+>)\\s*")

        fun read(lines: List<String>, sideways: Boolean): Diagram {
            lines.map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                if (Regex("^(subgraph|end|direction|style|classDef|class|click|linkStyle|accTitle|accDescr)\\b").containsMatchIn(line)) return@forEach
                statement(line)
            }
            return Diagram(nodes.values.toList(), edges.filter { it.from in nodes && it.to in nodes }.take(MAX_EDGES), sideways)
        }

        private fun statement(line: String) {
            var rest = line
            fun group(): List<String> {
                val out = ArrayList<String>()
                while (true) {
                    val (id, after) = node(rest) ?: return out
                    out += id
                    rest = after
                    if (!rest.trimStart().startsWith("&")) return out
                    rest = rest.trimStart().drop(1)
                }
            }
            var from = group()
            while (from.isNotEmpty()) {
                val direct = link.find(rest)
                val spoken = if (direct == null) labelled.find(rest) else null
                val match = direct ?: spoken ?: return
                val arrow = if (direct != null) direct.groupValues[1] else spoken!!.groupValues[2]
                val label = clean(if (direct != null) direct.groupValues[2] else spoken!!.groupValues[1])
                val dashed = '.' in match.value.replace(label, "")
                rest = rest.substring(match.range.last + 1)
                val to = group()
                if (arrow != "~~~") from.forEach { a -> to.forEach { b -> edges += DiagramEdge(a, b, label, dashed, '>' in arrow || 'o' in arrow || 'x' in arrow) } }
                from = to
            }
        }

        private fun node(text: String): Pair<String, String>? {
            val value = text.trimStart()
            val id = name.matchAt(value, 0)?.value ?: return null
            var rest = value.substring(id.length)
            var label: String? = null
            var shape = DiagramShape.BOX
            for ((open, close) in shapes) {
                if (!rest.startsWith(open)) continue
                val quoted = rest.substring(open.length).trimStart().startsWith("\"")
                val from = if (quoted) rest.indexOf('"', rest.indexOf('"') + 1).coerceAtLeast(open.length) else open.length
                val end = rest.indexOf(close, from)
                if (end < 0) continue
                label = clean(rest.substring(open.length, end))
                shape = when (open) { "{", "{{" -> DiagramShape.DECISION; "[(" -> DiagramShape.STORE; "([", "((" -> DiagramShape.START; "(" -> DiagramShape.ROUND; else -> DiagramShape.BOX }
                rest = rest.substring(end + close.length)
                break
            }
            rest = rest.replace(Regex("^:::[\\w-]+"), "")
            val known = nodes[id]
            if (known == null && nodes.size < MAX_NODES) nodes[id] = DiagramNode(id, label ?: id, shape)
            else if (known != null && label != null) nodes[id] = known.copy(label = label, shape = shape)
            return id to rest
        }
    }
}

data class DiagramSize(val width: Float, val height: Float)

/** Onde fica cada coisa. Os pontos de uma ligação vão da origem para o destino. */
class DiagramPlan(val width: Float, val height: Float, val boxes: Map<String, Box>, val links: List<Link>) {
    data class Box(val x: Float, val y: Float, val width: Float, val height: Float) {
        val centerX get() = x + width / 2
        val centerY get() = y + height / 2
    }

    class Link(val edge: DiagramEdge, val points: List<Pair<Float, Float>>)
}

/** Coloca as caixas por camadas, com as ligações a seguirem o mesmo sentido sempre que possível. */
object DiagramLayout {
    fun flow(diagram: Diagram, sideways: Boolean, gap: Float, layerGap: Float, sizeOf: (DiagramNode) -> DiagramSize): DiagramPlan {
        val ids = diagram.nodes.map { it.id }
        val next = ids.associateWith { id -> diagram.edges.filter { it.from == id && it.to != id }.map { it.to }.distinct() }
        // Uma volta atrás conta ao contrário, para haver sempre uma ordem.
        val back = HashSet<Pair<String, String>>()
        val seen = HashMap<String, Int>()
        fun visit(root: String) {
            val stack = ArrayDeque<Pair<String, Iterator<String>>>()
            seen[root] = 1; stack.addLast(root to next.getValue(root).iterator())
            while (stack.isNotEmpty()) {
                val (id, children) = stack.last()
                if (!children.hasNext()) { seen[id] = 2; stack.removeLast(); continue }
                val child = children.next()
                when (seen[child]) { null -> { seen[child] = 1; stack.addLast(child to next.getValue(child).iterator()) }; 1 -> back += id to child }
            }
        }
        val targets = diagram.edges.filter { it.from != it.to }.map { it.to }.toSet()
        (ids.filter { it !in targets } + ids).forEach { if (it !in seen) visit(it) }
        val links = diagram.edges.filter { it.from != it.to }.map { if (it.from to it.to in back) it.to to it.from else it.from to it.to }.distinct()

        val layer = ids.associateWithTo(HashMap()) { 0 }
        repeat(ids.size) {
            var moved = false
            links.forEach { (a, b) -> if (layer.getValue(b) <= layer.getValue(a)) { layer[b] = layer.getValue(a) + 1; moved = true } }
            if (!moved) return@repeat
        }

        // Uma ligação que salta camadas passa por pontos invisíveis, para não atravessar caixas.
        class Cell(val id: String, val across: Float, val along: Float) { var at = 0f }
        val sizes = diagram.nodes.associate { it.id to sizeOf(it) }
        val rows = List((layer.values.maxOrNull() ?: 0) + 1) { ArrayList<Cell>() }
        val cells = HashMap<String, Cell>()
        ids.forEach { id -> val s = sizes.getValue(id); Cell(id, if (sideways) s.height else s.width, if (sideways) s.width else s.height).also { cells[id] = it; rows[layer.getValue(id)] += it } }
        val chains = HashMap<Pair<String, String>, List<String>>()
        val near = HashMap<String, MutableList<String>>()
        links.forEach { (a, b) ->
            val chain = arrayListOf(a)
            for (level in layer.getValue(a) + 1 until layer.getValue(b)) Cell("$a>$b>$level", gap / 2, 0f).also { cells[it.id] = it; rows[level] += it; chain += it.id }
            chain += b
            chains[a to b] = chain
            chain.zipWithNext { x, y -> near.getOrPut(x) { ArrayList() } += y; near.getOrPut(y) { ArrayList() } += x }
        }
        fun spread(row: List<Cell>) { var x = 0f; row.forEach { it.at = x + it.across / 2; x += it.across + gap } }
        rows.forEach(::spread)
        val place = HashMap<String, Int>()
        fun index() = rows.forEach { row -> row.forEachIndexed { i, cell -> place[cell.id] = i } }
        index()
        repeat(6) { pass ->
            (if (pass % 2 == 0) rows.indices.drop(1) else rows.indices.reversed().drop(1)).forEach { r ->
                val before = rows[r + if (pass % 2 == 0) -1 else 1].mapTo(HashSet()) { it.id }
                val weight = rows[r].associateWith { cell -> near[cell.id].orEmpty().filter { it in before }.map { place.getValue(it) }.let { if (it.isEmpty()) place.getValue(cell.id).toDouble() else it.average() } }
                rows[r].sortBy { weight.getValue(it) }
                index()
            }
        }
        rows.forEach(::spread)
        // Cada caixa aproxima-se do meio das que lhe estão ligadas, sem passar por cima das vizinhas.
        repeat(8) { pass ->
            (if (pass % 2 == 0) rows else rows.reversed()).forEach { row ->
                val wanted = row.map { cell -> near[cell.id].orEmpty().map { cells.getValue(it).at }.let { if (it.isEmpty()) cell.at else it.average().toFloat() } }
                row.forEachIndexed { i, cell -> cell.at = if (i == 0) wanted[i] else maxOf(wanted[i], row[i - 1].at + (row[i - 1].across + cell.across) / 2 + gap) }
                val shift = (row.indices.map { wanted[it] - row[it].at }.average()).toFloat()
                row.forEach { it.at += shift }
            }
        }
        val left = rows.flatten().minOfOrNull { it.at - it.across / 2 } ?: 0f
        val total = (rows.flatten().maxOfOrNull { it.at + it.across / 2 } ?: 0f) - left
        val tops = ArrayList<Float>()
        val depths = rows.map { row -> row.maxOfOrNull { it.along } ?: 0f }
        depths.fold(0f) { y, depth -> tops += y; y + depth + layerGap }
        val length = tops.last() + depths.last()
        val boxes = ids.associateWith { id ->
            val cell = cells.getValue(id); val row = layer.getValue(id)
            val along = tops[row] + (depths[row] - cell.along) / 2; val across = cell.at - left - cell.across / 2
            if (sideways) DiagramPlan.Box(along, across, cell.along, cell.across) else DiagramPlan.Box(across, along, cell.across, cell.along)
        }
        fun point(across: Float, along: Float) = if (sideways) along to across else across to along
        val drawn = diagram.edges.map { edge ->
            if (edge.from == edge.to) {
                val box = boxes.getValue(edge.from)
                val right = box.x + box.width
                return@map DiagramPlan.Link(edge, listOf(right to box.centerY - 6, right + gap * 0.7f to box.centerY - 6, right + gap * 0.7f to box.centerY + 6, right to box.centerY + 6))
            }
            val reversed = edge.from to edge.to in back
            val chain = chains.getValue(if (reversed) edge.to to edge.from else edge.from to edge.to)
            // Ida e volta entre as mesmas caixas ficam lado a lado.
            val twin = diagram.edges.any { it.from == edge.to && it.to == edge.from }
            val aside = if (!twin) 0f else if (reversed) gap * 0.35f else -gap * 0.35f
            val points = ArrayList<Pair<Float, Float>>()
            chain.forEachIndexed { i, id ->
                val cell = cells.getValue(id); val row = layer[id] ?: (layer.getValue(chain[0]) + i)
                val middle = tops[row] + depths[row] / 2
                val x = cell.at - left + aside
                if (i > 0 && i < chain.lastIndex) { points += point(x, tops[row]); points += point(x, tops[row] + depths[row]) }
                else points += point(x, if (i == 0) middle + cell.along / 2 else middle - cell.along / 2)
            }
            DiagramPlan.Link(edge, if (reversed) points.reversed() else points)
        }
        val loops = if (diagram.edges.any { it.from == it.to }) gap else 0f
        return DiagramPlan((if (sideways) length else total) + loops, if (sideways) total else length, boxes, drawn)
    }
}
