package tomeko.hychatter.commands

//? if 1.8.9 {
import tomeko.hychatter.event.ClientSendMessageEvents
//?} else {
/*import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
*///?}
import com.google.gson.JsonParser
import tomeko.hychatter.config.HyChatterConfig
import tomeko.hychatter.utils.Debug
import tomeko.hychatter.utils.HypixelPackets
import java.net.URI
import java.util.Locale
import kotlin.concurrent.thread

/** Game names for completing /play, which is part of [tomeko.hychatter.automatic.HypixelCommands], and the aliases it accepts */
object PlayCommand {
    @Volatile private var games: Map<String, String> = emptyMap()
    @Volatile private var gameList: List<String> = emptyList()

    fun register() {
        thread(isDaemon = true) {
            try {
                val json =
                    //? if 1.8.9
                    JsonParser().parse(URI.create("https://data-v2.polyfrost.org/hytils/game_aliases.json").toURL().readText())
                    //? else
                    //JsonParser.parseString(URI.create("https://data-v2.polyfrost.org/hytils/game_aliases.json").toURL().readText())
                games = json.asJsonObject.entrySet().associate { it.key to it.value.asString }
                gameList = (games.keys + games.values).distinct()
            } catch (e: Exception) {
                Debug.forceLog("Failed to fetch /play game list: $e")
            }
        }

        ClientSendMessageEvents.MODIFY_COMMAND.register(::replaceAlias)
    }

    fun games(): List<String> = if (HyChatterConfig.autocompletePlayCommands) gameList else emptyList()

    /** Sends /play with the mode Hypixel knows in place of an alias from the list, and anything else as typed */
    private fun replaceAlias(command: String): String {
        if (!HypixelPackets.onHypixel || !HyChatterConfig.autocompletePlayCommands) return command
        val words = command.split(' ')
        if (words.size < 2 || !words[0].equals("play", ignoreCase = true)) return command

        val mode = games[words[1].lowercase(Locale.ENGLISH)] ?: return command
        return (listOf(words[0], mode) + words.drop(2)).joinToString(" ")
    }
}
