package tomeko.hychatter.automatic

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.RootCommandNode
//? if fabric {
/*import net.minecraft.client.Minecraft
*///?}
import org.polyfrost.oneconfig.utils.v1.JsonUtils
import tomeko.hychatter.commands.PlayCommand
import tomeko.hychatter.utils.Debug
import tomeko.hychatter.utils.HypixelPackets
import java.util.concurrent.CompletableFuture

/**
 * Hypixel's commands, so the client can complete them: Hypixel suggests nothing after its own commands on any version,
 * and leaves aliases like /f and /g out of the command tree it sends to modern clients.
 * The copy in the jar is replaced by the one on data-v2 once that downloads.
 */
object HypixelCommands {
    private const val URL = "https://data-v2.polyfrost.org/hychatter/commands.json"
    private const val FORMAT = 1

    private enum class Arg(val greedy: Boolean) { PLAYER(false), PLAYERS(true), GAME(false), WORD(false), TEXT(true) }

    private class Spec(val args: List<Arg>, val sub: Map<String, Spec>, val remember: Boolean)

    /** Every command by name, aliases included */
    @Volatile private var commands: Map<String, Spec> = emptyMap()
    @Volatile private var dispatcher: CommandDispatcher<Any>? = null
    private val SOURCE = Any()

    fun register() {
        load(javaClass.getResourceAsStream("/assets/hychatter/commands.json")?.reader()?.use { JsonParser().parse(it) }, "bundled")
        JsonUtils.parseFromUrlAsync(URL) { load(it, "downloaded") }
    }

    private fun load(json: JsonElement?, source: String) {
        try {
            val root = json?.takeIf { it.isJsonObject }?.asJsonObject ?: return
            if (root.get("format")?.asInt != FORMAT) {
                Debug.log("Ignoring $source command data in an unknown format")
                return
            }

            val parsed = LinkedHashMap<String, Spec>()
            for ((name, value) in root.getAsJsonObject("commands").entrySet()) {
                val command = value.asJsonObject
                val spec = parse(command, command.get("remember")?.asBoolean ?: false)
                parsed[name] = spec
                command.getAsJsonArray("aliases")?.forEach { parsed[it.asString] = spec }
            }
            commands = parsed
            dispatcher = null
            //? if fabric
            //Minecraft.getInstance().execute(::patchCurrent)
        } catch (e: Exception) {
            Debug.forceLog("Failed to read $source command data: $e")
        }
    }

    private fun parse(json: JsonElement, remember: Boolean): Spec {
        if (json.isJsonArray) return Spec(args(json.asJsonArray), emptyMap(), remember)
        val command = json.asJsonObject
        val sub = command.getAsJsonObject("sub")?.entrySet()?.associate { (name, value) -> name to parse(value, remember) }
        return Spec(command.getAsJsonArray("takes")?.let(::args) ?: emptyList(), sub ?: emptyMap(), remember)
    }

    // an unknown kind becomes free text, which accepts anything without suggesting
    private fun args(array: JsonArray): List<Arg> =
        array.map { kind -> Arg.values().firstOrNull { it.name.equals(kind.asString, ignoreCase = true) } ?: Arg.TEXT }

    private fun <S> nodes(): List<CommandNode<S>> = commands.map { (name, spec) -> literal<S>(name, spec).build() }

    private fun <S> literal(name: String, spec: Spec): LiteralArgumentBuilder<S> {
        val node = LiteralArgumentBuilder.literal<S>(name).executes { 1 }
        for ((subName, subSpec) in spec.sub) node.then(literal<S>(subName, subSpec))
        arguments<S>(spec)?.let { node.then(it) }
        return node
    }

    /**
     * Each argument is optional, and free text follows the last one, so a reason, message or extra argument never shows
     * as an error. Only an unknown subcommand of a command without arguments of its own does, like /g zzqq.
     */
    private fun <S> arguments(spec: Spec): ArgumentBuilder<S, *>? {
        val args = when {
            spec.args.isEmpty() -> if (spec.sub.isEmpty()) listOf(Arg.TEXT) else emptyList()
            spec.args.last().greedy -> spec.args
            else -> spec.args + Arg.TEXT
        }

        var next: ArgumentBuilder<S, *>? = null
        for (i in args.indices.reversed()) {
            val arg = args[i]
            val type = if (arg.greedy) StringArgumentType.greedyString() else StringArgumentType.word()
            val node = RequiredArgumentBuilder.argument<S, String>("${arg.name.lowercase()}$i", type).executes { 1 }
            suggestions<S>(arg)?.let { node.suggests(it) }
            next?.let { node.then(it) }
            next = node
        }
        return next
    }

    private fun <S> suggestions(arg: Arg): SuggestionProvider<S>? = when (arg) {
        Arg.PLAYER -> SuggestionProvider { _, builder -> suggest(builder, builder.remaining, NameAutocomplete.names(), emptySet()) }
        Arg.PLAYERS -> SuggestionProvider { _, builder ->
            val start = builder.remaining.lastIndexOf(' ') + 1
            val typed = builder.remaining.substring(0, start).split(' ').filter { it.isNotEmpty() }.map { it.lowercase() }.toSet()
            suggest(builder.createOffset(builder.start + start), builder.remaining.substring(start), NameAutocomplete.names(), typed)
        }
        Arg.GAME -> SuggestionProvider { _, builder -> suggest(builder, builder.remaining, PlayCommand.games(), emptySet()) }
        else -> null
    }

    private fun suggest(builder: SuggestionsBuilder, partial: String, options: Collection<String>, exclude: Set<String>): CompletableFuture<Suggestions> {
        val lowercase = partial.lowercase()
        for (option in options) {
            val key = option.lowercase()
            if (key.startsWith(lowercase) && key !in exclude) builder.suggest(option)
        }
        return builder.buildFuture()
    }

    /** [dispatcher] with Hypixel's own nodes for these commands replaced by ours, and the aliases it leaves out added */
    fun <S> patch(dispatcher: CommandDispatcher<S>): CommandDispatcher<S> {
        if (!HypixelPackets.onHypixel || commands.isEmpty()) return dispatcher

        val root = RootCommandNode<S>()
        for (child in dispatcher.root.children) {
            if (child.name !in commands) root.addChild(child)
        }
        for (node in nodes<S>()) root.addChild(node)
        return CommandDispatcher(root)
    }

    //? if fabric {
    /*/** Patches the tree the server already sent, for when we learn we're on Hypixel, or the data changes, after it came */
    fun patchCurrent() {
        (Minecraft.getInstance().connection as? HypixelCommandTree)?.`hychatter$patchCommands`()
    }
    *///?}

    /** Completions for the word before the cursor in one of these commands, or null for any other input */
    fun complete(textBeforeCursor: String): List<String>? {
        if (!HypixelPackets.onHypixel || !textBeforeCursor.startsWith("/")) return null
        val input = textBeforeCursor.substring(1)
        val space = input.indexOf(' ')
        if (space < 0 || input.substring(0, space) !in commands) return null

        val dispatcher = dispatcher ?: CommandDispatcher(RootCommandNode<Any>().also { root -> nodes<Any>().forEach(root::addChild) })
            .also { dispatcher = it }
        val suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse(input, SOURCE), input.length).getNow(null) ?: return null
        val wordStart = input.lastIndexOf(' ') + 1
        return suggestions.list.filter { it.range.start == wordStart }.map { it.text }
    }

    /** The player names in a sent command (without its slash) that go into the name history */
    fun rememberedNames(command: String): List<String> {
        val words = command.trim().split(Regex(" +"))
        var spec = commands[words[0].lowercase()]?.takeIf { it.remember } ?: return emptyList()
        var i = 1
        while (i < words.size) {
            spec = spec.sub[words[i].lowercase()] ?: break
            i++
        }

        val names = mutableListOf<String>()
        for (arg in spec.args) {
            if (arg == Arg.PLAYER) words.getOrNull(i)?.let(names::add)
            if (arg == Arg.PLAYERS) names += words.drop(i)
            if (arg.greedy) break
            i++
        }
        return names.filter(AutocompleteCore::isValidUsername)
    }
}
