#include "highlighter.h"

#include <algorithm>
#include <string>
#include <unordered_set>

namespace amatch::editor {

enum class Family { Code, Markup, Markdown, Data };

struct Language {
    std::string_view name;
    std::string_view extensions;  // extensões e nomes completos em minúsculas, separados por espaços
    Family family = Family::Code;
    std::string_view line{}, open{}, close{};
    std::string_view words{}, constants{}, primitives{}, types{}, members{};
    bool nestedComments = false, tripleQuotes = false, tripleSingle = false, backtick = false;
    bool interpolation = false;     // "${…}" e $nome dentro de aspas duplas
    bool singleQuoteChar = false;   // 'a' é um carácter
    bool multilineStrings = false, preprocessor = false, annotations = false, dollarVariables = false;
    bool dashedWords = false, ignoreCase = false, plainIdentifiers = false;
    std::vector<Snippet> snippets{};

    std::unordered_set<std::string_view> keywordSet{}, constantSet{}, primitiveSet{};
};

namespace {

enum Mode : uint8_t {
    None, Block, DocBlock, Double, Single, TripleDouble, TripleSingle, Backtick, Interpolation, Brace,
    XmlTag, XmlDouble, XmlSingle, CData, Fence, RawString
};

Mode top(LineState state) { return static_cast<Mode>(state & 0xff); }
LineState push(LineState state, Mode mode) { return (state >> 56) ? state : (state << 8 | mode); }
LineState pop(LineState state) { return state >> 8; }

bool isDigit(char16_t ch) { return ch >= u'0' && ch <= u'9'; }
bool isUpper(char16_t ch) { return ch >= u'A' && ch <= u'Z'; }
bool isWordStart(char16_t ch) { return ch == u'_' || (ch >= u'a' && ch <= u'z') || isUpper(ch) || (ch >= 0xc0 && ch != 0xd7 && ch != 0xf7 && ch < 0x2000) || (ch >= 0x2c00 && ch < 0xd800); }
bool isWord(char16_t ch) { return isWordStart(ch) || isDigit(ch); }

template <typename Visit>
void split(std::string_view text, Visit visit) {
    size_t at = 0;
    while (at < text.size()) {
        const size_t end = std::min(text.find(' ', at), text.size());
        if (end > at) visit(text.substr(at, end - at));
        at = end + 1;
    }
}

constexpr std::string_view kKotlinWords = "abstract actual annotation as break by catch class companion const constructor continue crossinline data do dynamic else enum expect external final finally for fun get if import in infix init inline inner interface internal is lateinit noinline object open operator out override package private protected public reified return sealed set suspend tailrec throw try typealias val var vararg when where while";
constexpr std::string_view kJavaWords = "abstract assert break case catch class const continue default do else enum exports extends final finally for goto if implements import instanceof interface module native new non-sealed package permits private protected public record return sealed static strictfp switch synchronized throw throws transient try var volatile while yield";
constexpr std::string_view kAndroidTypes = "Activity AlertDialog Application Array ArrayList Bitmap Boolean BroadcastReceiver Build Bundle Button ByteArray Canvas Char CharSequence Color ComponentActivity Context Double Drawable EditText Exception File Float Fragment Handler HashMap ImageView Int IllegalArgumentException IllegalStateException Intent IOException LayoutInflater LinearLayout List Log Long Looper Map MotionEvent MutableList MutableMap Notification Paint RecyclerView Regex Runnable Service Set SharedPreferences StringBuilder String System TextView Thread Throwable Toast Uri View ViewGroup ViewModel WebView";
constexpr std::string_view kKotlinTypes = "Alignment Any Arrangement Box Card Channel Column Composable CoroutineScope Deferred Dispatchers DisposableEffect Flow FlowRow Icon IconButton IntArray IntRange Iterable Job LaunchedEffect LazyColumn LazyRow LongArray MaterialTheme Modifier Mutex MutableStateFlow Nothing Number OutlinedTextField Pair Preview Result Row Scaffold Sequence Spacer State StateFlow Surface Text TextButton TextField TopAppBar Triple Unit";
constexpr std::string_view kKotlinMembers = "add addAll also any apply associate associateBy async await background buildList buildString clickable coerceAtLeast coerceAtMost coerceIn collect collectAsState contains copy count currentTimeMillis delay distinct drop emptyList emptyMap endsWith error fillMaxSize fillMaxWidth filter filterNotNull find findViewById finish first firstOrNull flatMap flow fold forEach forEachIndexed format getOrDefault getOrElse getOrNull getString getSystemService groupBy height indexOf indices invokeOnCompletion isBlank isEmpty isNotBlank isNotEmpty isNullOrBlank isNullOrEmpty joinToString last lastOrNull launch lazy let lines listOf lowercase makeText map mapNotNull mapOf max maxByOrNull maxOf min minOf mutableListOf mutableMapOf mutableSetOf mutableStateListOf mutableStateOf none onBackPressed onClick onCreate onDestroy onPause onResume onStart onStop padding partition plus postDelayed print println putExtra readText reduce remember rememberCoroutineScope rememberSaveable remove removePrefix removeSuffix repeat replace require requireNotNull reversed run runBlocking runCatching runOnUiThread setContent setContentView setOf setOnClickListener shuffled size sleep sortedBy sortedByDescending sorted split startActivity startsWith stateIn substring substringAfter substringBefore sum sumOf supervisorScope take takeIf to toByteArray toDouble toFloat toInt toIntOrNull toList toLong toMap toMutableList toSet toString trim trimEnd trimIndent trimStart uppercase use values weight width with withContext withIndex writeText zip";
constexpr std::string_view kJavaMembers = "add append charAt clear close collect compareTo contains containsKey entrySet equals equalsIgnoreCase filter findViewById finish forEach format get getClass getOrDefault getString getSystemService hashCode indexOf isEmpty iterator join keySet length makeText map matches onClick onCreate onDestroy onPause onResume onStart onStop parseInt post postDelayed print printf println put putExtra remove replace replaceAll runOnUiThread setContentView setOnClickListener setText show size sleep sort split startActivity startsWith stream substring toArray toCharArray toList toLowerCase toString toUpperCase trim valueOf values";
constexpr std::string_view kCppWords = "alignas alignof asm auto break case catch class co_await co_return co_yield concept const const_cast consteval constexpr constinit continue decltype default delete do dynamic_cast else enum explicit export extern final for friend goto if import inline module mutable namespace new noexcept operator override private protected public register reinterpret_cast requires return sizeof static static_assert static_cast struct switch template this thread_local throw try typedef typeid typename union using virtual volatile while";
constexpr std::string_view kCppPrimitives = "bool char char16_t char32_t char8_t double float int int16_t int32_t int64_t int8_t long ptrdiff_t short signed size_t ssize_t uint16_t uint32_t uint64_t uint8_t uintptr_t unsigned void wchar_t";
constexpr std::string_view kCppMembers = "array atomic back begin cend cerr clear cout data emplace emplace_back empty end endl erase filesystem find first forward front function get insert lock_guard make_pair make_shared make_unique map max memcpy memset min move mutex nullopt optional pair pop_back printf push_back reserve resize second shared_ptr size snprintf sort span std string string_view strlen substr swap thread to_string tuple unique_ptr unordered_map unordered_set variant vector";
constexpr std::string_view kJsWords = "as async await break case catch class const continue debugger default delete do else export extends finally for from function get if import in instanceof let new of return set static super switch throw try typeof var void while with yield";
constexpr std::string_view kTsWords = "abstract as asserts async await break case catch class const continue debugger declare default delete do else enum export extends finally for from function get if implements import in infer instanceof interface is keyof let namespace new of override private protected public readonly return satisfies set static super switch throw try type typeof var void while with yield";
constexpr std::string_view kJsTypes = "Array Boolean Date Error Function JSON Map Math Number Object Promise Proxy Reflect RegExp Set String Symbol WeakMap WeakSet";
constexpr std::string_view kJsMembers = "addEventListener all appendChild assign catch charAt classList concat console createElement document entries every fetch filter find findIndex flat flatMap forEach from getElementById includes indexOf innerHTML isArray join json keys length localStorage log map match parse parseFloat parseInt pop preventDefault push querySelector querySelectorAll reduce replace resolve reverse setInterval setTimeout shift slice some sort splice split startsWith stringify substring test textContent then toFixed toLowerCase toString toUpperCase trim unshift useCallback useEffect useMemo useRef useState values window";

std::vector<Language> makeLanguages() {
    std::vector<Language> all;
    static const std::string kotlinTypes = std::string(kKotlinTypes) + " " + std::string(kAndroidTypes);
    const std::vector<Snippet> kotlinSnippets = {
        {"fun", "função", "fun $0() {\n    \n}"}, {"main", "função principal", "fun main() {\n    $0\n}"},
        {"class", "classe", "class $0 {\n    \n}"}, {"data class", "classe de dados", "data class $0(\n    val \n)"},
        {"if", "condição", "if ($0) {\n    \n}"}, {"ifelse", "if e else", "if ($0) {\n    \n} else {\n    \n}"},
        {"for", "ciclo for", "for (item in $0) {\n    \n}"}, {"while", "ciclo while", "while ($0) {\n    \n}"},
        {"when", "seleção when", "when ($0) {\n    else -> \n}"}, {"try", "try/catch", "try {\n    $0\n} catch (error: Exception) {\n    \n}"},
        {"composable", "função Compose", "@Composable\nfun $0() {\n    \n}"},
        {"onCreate", "Activity.onCreate", "override fun onCreate(savedInstanceState: Bundle?) {\n    super.onCreate(savedInstanceState)\n    $0\n}"},
        {"remember", "estado Compose", "var $0 by remember { mutableStateOf() }"},
    };
    const std::vector<Snippet> javaSnippets = {
        {"main", "método principal", "public static void main(String[] args) {\n    $0\n}"}, {"class", "classe", "public class $0 {\n    \n}"},
        {"if", "condição", "if ($0) {\n    \n}"}, {"for", "ciclo for", "for (int i = 0; i < $0; i++) {\n    \n}"},
        {"foreach", "ciclo for-each", "for (var item : $0) {\n    \n}"}, {"while", "ciclo while", "while ($0) {\n    \n}"},
        {"switch", "seleção", "switch ($0) {\n    case :\n        break;\n    default:\n        break;\n}"},
        {"try", "try/catch", "try {\n    $0\n} catch (Exception error) {\n    \n}"}, {"sout", "System.out.println", "System.out.println($0);"},
        {"onCreate", "Activity.onCreate", "@Override\nprotected void onCreate(Bundle savedInstanceState) {\n    super.onCreate(savedInstanceState);\n    $0\n}"},
    };
    const std::vector<Snippet> cSnippets = {
        {"main", "função principal", "int main(int argc, char** argv) {\n    $0\n    return 0;\n}"}, {"if", "condição", "if ($0) {\n    \n}"},
        {"for", "ciclo for", "for (int i = 0; i < $0; ++i) {\n    \n}"}, {"while", "ciclo while", "while ($0) {\n    \n}"},
        {"switch", "seleção", "switch ($0) {\n    case 0:\n        break;\n    default:\n        break;\n}"}, {"struct", "estrutura", "struct $0 {\n    \n};"},
        {"include", "#include", "#include <$0>"},
    };
    auto cppSnippets = cSnippets;
    cppSnippets.push_back({"class", "classe", "class $0 {\npublic:\n    \n};"});
    cppSnippets.push_back({"foreach", "ciclo por intervalo", "for (const auto& item : $0) {\n    \n}"});
    const std::vector<Snippet> jsSnippets = {
        {"function", "função", "function $0() {\n    \n}"}, {"arrow", "função seta", "const $0 = () => {\n    \n};"}, {"if", "condição", "if ($0) {\n    \n}"},
        {"for", "ciclo for", "for (let i = 0; i < $0; i++) {\n    \n}"}, {"forof", "ciclo for...of", "for (const item of $0) {\n    \n}"},
        {"class", "classe", "class $0 {\n    constructor() {\n        \n    }\n}"}, {"try", "try/catch", "try {\n    $0\n} catch (error) {\n    \n}"}, {"log", "console.log", "console.log($0);"},
    };

    all.push_back({.name = "Texto", .extensions = "", .family = Family::Data, .plainIdentifiers = true});
    all.push_back({.name = "Kotlin", .extensions = "kt kts", .line = "//", .open = "/*", .close = "*/", .words = kKotlinWords,
        .constants = "false null super this true", .types = kotlinTypes, .members = kKotlinMembers, .nestedComments = true,
        .tripleQuotes = true, .interpolation = true, .singleQuoteChar = true, .annotations = true, .snippets = kotlinSnippets});
    all.push_back({.name = "Java", .extensions = "java", .line = "//", .open = "/*", .close = "*/", .words = kJavaWords,
        .constants = "false null super this true", .primitives = "boolean byte char double float int long short void", .types = kAndroidTypes, .members = kJavaMembers,
        .tripleQuotes = true, .singleQuoteChar = true, .annotations = true, .snippets = javaSnippets});
    all.push_back({.name = "C++", .extensions = "cpp cc cxx hpp hh hxx h inl ipp", .line = "//", .open = "/*", .close = "*/", .words = kCppWords,
        .constants = "false nullptr true NULL", .primitives = kCppPrimitives, .members = kCppMembers, .singleQuoteChar = true, .preprocessor = true, .snippets = cppSnippets});
    all.push_back({.name = "C", .extensions = "c", .line = "//", .open = "/*", .close = "*/",
        .words = "auto break case const continue default do else enum extern for goto if inline register restrict return sizeof static struct switch typedef union volatile while",
        .constants = "false true NULL", .primitives = kCppPrimitives, .members = "calloc exit fclose fopen fprintf free malloc memcpy memset printf realloc scanf snprintf strcmp strcpy strlen strncpy",
        .singleQuoteChar = true, .preprocessor = true, .snippets = cSnippets});
    all.push_back({.name = "JavaScript", .extensions = "js jsx mjs cjs", .line = "//", .open = "/*", .close = "*/", .words = kJsWords,
        .constants = "false Infinity NaN null this true undefined", .types = kJsTypes, .members = kJsMembers, .backtick = true, .annotations = true, .snippets = jsSnippets});
    all.push_back({.name = "TypeScript", .extensions = "ts tsx mts cts", .line = "//", .open = "/*", .close = "*/", .words = kTsWords,
        .constants = "false Infinity NaN null this true undefined", .primitives = "any bigint boolean never number object string symbol unknown void", .types = kJsTypes, .members = kJsMembers,
        .backtick = true, .annotations = true, .snippets = jsSnippets});
    all.push_back({.name = "Dart", .extensions = "dart", .line = "//", .open = "/*", .close = "*/",
        .words = "abstract as assert async await base break case catch class const continue covariant default deferred do dynamic else enum export extends extension external factory final finally for get hide if implements import in interface is late library mixin new on operator part required rethrow return sealed set show static switch sync throw try typedef var when while with yield",
        .constants = "false null super this true", .primitives = "bool double int num void", .types = "BuildContext Column Container Future List Map Row Scaffold Set State StatefulWidget StatelessWidget Stream String Text Widget",
        .tripleQuotes = true, .tripleSingle = true, .interpolation = true, .annotations = true, .snippets = jsSnippets});
    all.push_back({.name = "Rust", .extensions = "rs", .line = "//", .open = "/*", .close = "*/",
        .words = "as async await break const continue crate dyn else enum extern fn for if impl in let loop match mod move mut pub ref return static struct super trait type union unsafe use where while",
        .constants = "false self true Self", .primitives = "bool char f32 f64 i128 i16 i32 i64 i8 isize str u128 u16 u32 u64 u8 usize", .types = "Arc Box Err HashMap None Ok Option Rc Result Some String Vec",
        .members = "as_str clone collect expect format into iter len map new println push to_string unwrap unwrap_or", .nestedComments = true, .singleQuoteChar = true, .snippets = {{"fn", "função", "fn $0() {\n    \n}"}, {"main", "função principal", "fn main() {\n    $0\n}"}}});
    all.push_back({.name = "Go", .extensions = "go", .line = "//", .open = "/*", .close = "*/",
        .words = "break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var",
        .constants = "false iota nil true", .primitives = "bool byte complex128 error float32 float64 int int16 int32 int64 int8 rune string uint uint16 uint32 uint64 uint8",
        .members = "append cap close copy delete fmt len make new panic Printf Println recover Sprintf", .backtick = true, .singleQuoteChar = true, .snippets = {{"func", "função", "func $0() {\n    \n}"}, {"main", "função principal", "func main() {\n    $0\n}"}, {"iferr", "tratar erro", "if err != nil {\n    return $0\n}"}}});
    all.push_back({.name = "Swift", .extensions = "swift", .line = "//", .open = "/*", .close = "*/",
        .words = "actor as associatedtype async await break case catch class continue default defer deinit do else enum extension fallthrough fileprivate final for func guard if import in init inout internal is lazy let mutating open operator override private protocol public repeat rethrows return static struct subscript switch throw throws try typealias var weak where while",
        .constants = "false nil self super true Self", .nestedComments = true, .tripleQuotes = true, .annotations = true});
    all.push_back({.name = "PHP", .extensions = "php", .line = "//", .open = "/*", .close = "*/",
        .words = "abstract and array as break case catch class clone const continue declare default do echo else elseif empty enum extends final finally fn for foreach function global goto if implements include include_once instanceof interface isset list match namespace new or print private protected public readonly require require_once return static switch throw trait try unset use var while xor yield",
        .constants = "false null this true", .multilineStrings = true, .dollarVariables = true});
    all.push_back({.name = "Groovy", .extensions = "gradle groovy", .line = "//", .open = "/*", .close = "*/",
        .words = "as assert break case catch class continue def default do else enum extends final finally for if implements import in instanceof interface new package private protected public return static switch throw throws trait try var while",
        .constants = "false null super this true", .primitives = "boolean byte char double float int long short void",
        .members = "android api applicationId apply buildFeatures buildTypes classpath compileOptions compileSdk debugImplementation defaultConfig dependencies google implementation kotlinOptions mavenCentral minSdk namespace plugin plugins proguardFiles release repositories sourceCompatibility targetCompatibility targetSdk testImplementation versionCode versionName",
        .tripleQuotes = true, .tripleSingle = true, .interpolation = true, .annotations = true});
    all.push_back({.name = "Python", .extensions = "py pyw pyi", .line = "#",
        .words = "and as assert async await break case class continue def del elif else except finally for from global if import in is lambda match nonlocal not or pass raise return try while with yield",
        .constants = "False None True cls self", .primitives = "bool bytes dict float frozenset int list object set str tuple", .types = "Exception IndexError KeyError RuntimeError TypeError ValueError",
        .members = "abs all any append close enumerate extend filter format get input insert isinstance items join json keys len lower map max min open os pop print range read replace reversed round sorted split startswith strip sum super sys update upper values write zip",
        .tripleQuotes = true, .tripleSingle = true, .annotations = true,
        .snippets = {{"def", "função", "def $0():\n    pass"}, {"class", "classe", "class $0:\n    def __init__(self):\n        pass"}, {"main", "ponto de entrada", "if __name__ == \"__main__\":\n    $0"},
            {"for", "ciclo for", "for item in $0:\n    pass"}, {"try", "try/except", "try:\n    $0\nexcept Exception as error:\n    pass"}, {"with", "abrir ficheiro", "with open($0) as file:\n    pass"}}});
    all.push_back({.name = "Ruby", .extensions = "rb gemfile rakefile podfile", .line = "#",
        .words = "alias and begin break case class def defined? do else elsif end ensure for if in module next not or redo rescue retry return super then undef unless until when while yield",
        .constants = "false nil self true", .multilineStrings = true, .annotations = true});
    all.push_back({.name = "Shell", .extensions = "sh bash zsh .bashrc .profile .zshrc", .line = "#",
        .words = "case do done elif else esac export fi for function if in local readonly return select set shift source then trap unset until while",
        .constants = "false true", .members = "awk basename cat cd chmod cp curl cut dirname echo exec exit find git grep head kill ln ls mkdir mktemp mv printf pwd read rm sed sleep sort tail tar test touch tr uname uniq wc xargs",
        .multilineStrings = true, .dollarVariables = true, .dashedWords = true, .plainIdentifiers = true,
        .snippets = {{"if", "condição", "if [ $0 ]; then\n    \nfi"}, {"for", "ciclo for", "for item in $0; do\n    \ndone"}, {"case", "seleção", "case \"$0\" in\n    *) ;;\nesac"}, {"function", "função", "$0() {\n    \n}"}}});
    all.push_back({.name = "CMake", .extensions = "cmake cmakelists.txt", .line = "#",
        .words = "add_compile_definitions add_compile_options add_custom_command add_custom_target add_definitions add_executable add_library add_subdirectory add_test cmake_minimum_required configure_file else elseif enable_language endforeach endfunction endif endmacro endwhile execute_process file find_library find_package foreach function get_filename_component if include include_directories install list macro message option project return set set_property set_target_properties string target_compile_definitions target_compile_features target_compile_options target_include_directories target_link_libraries target_sources unset while",
        .constants = "FALSE OFF ON TRUE", .dollarVariables = true, .plainIdentifiers = true});
    all.push_back({.name = "Makefile", .extensions = "mk makefile gnumakefile", .line = "#", .words = "define else endef endif export ifdef ifeq ifndef ifneq include override unexport", .dollarVariables = true, .plainIdentifiers = true});
    all.push_back({.name = "Dockerfile", .extensions = "dockerfile", .line = "#", .words = "ADD ARG CMD COPY ENTRYPOINT ENV EXPOSE FROM HEALTHCHECK LABEL ONBUILD RUN SHELL STOPSIGNAL USER VOLUME WORKDIR AS", .dollarVariables = true, .plainIdentifiers = true});
    all.push_back({.name = "SQL", .extensions = "sql", .line = "--", .open = "/*", .close = "*/",
        .words = "add all alter and as asc begin between by case check column commit constraint create cross database default delete desc distinct drop else end exists foreign from full group having if in index inner insert into is join key left like limit not null offset on or order outer primary references right rollback select set table then transaction trigger union unique update values view when where with",
        .constants = "false true", .primitives = "bigint blob boolean char date datetime decimal double float int integer numeric real text timestamp uuid varchar", .multilineStrings = true, .ignoreCase = true, .plainIdentifiers = true});
    all.push_back({.name = "CSS", .extensions = "css scss less", .open = "/*", .close = "*/", .words = "important from to", .annotations = true, .dashedWords = true, .plainIdentifiers = true});
    all.push_back({.name = "JSON", .extensions = "json jsonc json5 webmanifest", .family = Family::Data, .line = "//", .constants = "false null true"});
    all.push_back({.name = "YAML", .extensions = "yaml yml", .family = Family::Data, .line = "#", .constants = "false no null off on true yes"});
    all.push_back({.name = "TOML", .extensions = "toml", .family = Family::Data, .line = "#", .constants = "false true", .tripleQuotes = true});
    all.push_back({.name = "Properties", .extensions = "properties ini cfg conf env gitignore editorconfig pro", .family = Family::Data, .line = "#", .constants = "false true"});
    all.push_back({.name = "XML", .extensions = "xml svg html htm xhtml plist", .family = Family::Markup, .open = "<!--", .close = "-->",
        .types = "Button EditText FrameLayout ImageView LinearLayout ScrollView TextView View activity application intent-filter manifest resources service uses-permission",
        .members = "android:background android:id android:label android:layout_height android:layout_marginTop android:layout_width android:name android:onClick android:orientation android:padding android:src android:text android:textColor android:textSize match_parent wrap_content",
        .snippets = {{"TextView", "texto", "<TextView\n    android:layout_width=\"wrap_content\"\n    android:layout_height=\"wrap_content\"\n    android:text=\"$0\" />"},
            {"Button", "botão", "<Button\n    android:id=\"@+id/$0\"\n    android:layout_width=\"wrap_content\"\n    android:layout_height=\"wrap_content\" />"},
            {"LinearLayout", "contentor", "<LinearLayout\n    android:layout_width=\"match_parent\"\n    android:layout_height=\"match_parent\"\n    android:orientation=\"vertical\">\n    $0\n</LinearLayout>"}}});
    all.push_back({.name = "Markdown", .extensions = "md markdown", .family = Family::Markdown});

    for (Language& language : all) {
        split(language.words, [&](std::string_view word) { language.keywordSet.insert(word); });
        split(language.constants, [&](std::string_view word) { language.constantSet.insert(word); });
        split(language.primitives, [&](std::string_view word) { language.primitiveSet.insert(word); });
    }
    return all;
}

const std::vector<Language>& languages() {
    static const std::vector<Language> all = makeLanguages();
    return all;
}

struct Lexer {
    const Language& language;
    std::u16string_view line;
    std::vector<Span>& out;
    size_t at = 0;
    LineState state;

    bool starts(std::string_view text, size_t from) const {
        if (text.empty() || from + text.size() > line.size()) return false;
        for (size_t i = 0; i < text.size(); ++i) if (line[from + i] != static_cast<unsigned char>(text[i])) return false;
        return true;
    }
    bool starts(std::string_view text) const { return starts(text, at); }

    void emit(size_t start, size_t end, Token kind) {
        if (start >= end) return;
        if (!out.empty() && out.back().kind == kind && out.back().end == static_cast<int>(start)) out.back().end = static_cast<int>(end);
        else out.push_back({static_cast<int>(start), static_cast<int>(end), kind});
    }

    void comment(size_t start, size_t end, Token kind) {
        size_t from = start;
        for (size_t i = start; i < end;) {
            if (!(isWordStart(line[i]) || line[i] == u'@') || (i > start && isWord(line[i - 1]))) { ++i; continue; }
            size_t stop = i + 1;
            while (stop < end && isWord(line[stop])) ++stop;
            const auto word = line.substr(i, stop - i);
            const bool todo = word == u"TODO" || word == u"FIXME" || word == u"XXX" || word == u"HACK";
            if (todo || (kind == Token::DocComment && word[0] == u'@' && word.size() > 1)) {
                emit(from, i, kind);
                emit(i, stop, todo ? Token::Todo : Token::DocTag);
                from = stop;
            }
            i = stop;
        }
        emit(from, end, kind);
    }

    void insideComment() {
        const Token kind = top(state) == DocBlock ? Token::DocComment : Token::Comment;
        const size_t start = at;
        while (at < line.size()) {
            if (starts(language.close)) {
                at += language.close.size();
                state = pop(state);
                if (top(state) != Block && top(state) != DocBlock) { comment(start, at, kind); return; }
            } else if (language.nestedComments && starts(language.open)) {
                at += language.open.size();
                state = push(state, top(state));
            } else {
                ++at;
            }
        }
        comment(start, at, kind);
    }

    void insideString() {
        const Mode mode = top(state);
        const bool triple = mode == TripleDouble || mode == TripleSingle;
        const char16_t quote = mode == Double || mode == TripleDouble || mode == XmlDouble ? u'"' : mode == Backtick ? u'`' : u'\'';
        const bool escapes = mode != XmlDouble && mode != XmlSingle && !(mode == TripleDouble && language.interpolation && !language.tripleSingle) &&
            !(mode == Backtick && language.name == "Go") && !(mode == Single && language.dollarVariables);
        const bool names = (language.interpolation && (mode == Double || mode == TripleDouble)) || (language.dollarVariables && mode == Double);
        const bool braces = names || (mode == Backtick && language.name != "Go");
        const Token kind = mode == Single && language.singleQuoteChar ? Token::Character : Token::String;
        size_t start = at;
        while (at < line.size()) {
            const char16_t ch = line[at];
            if (ch == u'\\' && escapes) {
                emit(start, at, kind);
                start = at;
                at = std::min(line.size(), at + 2);
                emit(start, at, Token::Constant);
                start = at;
            } else if (ch == quote && (!triple || (at + 2 < line.size() && line[at + 1] == quote && line[at + 2] == quote))) {
                at += triple ? 3 : 1;
                emit(start, at, kind);
                state = pop(state);
                return;
            } else if (ch == u'$' && braces && at + 1 < line.size() && line[at + 1] == u'{') {
                emit(start, at, kind);
                emit(at, at + 2, Token::Keyword);
                at += 2;
                state = push(state, Interpolation);
                return;
            } else if (ch == u'$' && names && at + 1 < line.size() && isWordStart(line[at + 1])) {
                emit(start, at, kind);
                start = at++;
                while (at < line.size() && isWord(line[at])) ++at;
                emit(start, at, Token::Variable);
                start = at;
            } else {
                ++at;
            }
        }
        emit(start, at, kind);
        const bool continues = triple || mode == Backtick || mode == XmlDouble || mode == XmlSingle || language.multilineStrings ||
            (!line.empty() && line.back() == u'\\' && language.preprocessor);
        if (!continues) state = pop(state);
    }

    void number() {
        const size_t start = at++;
        while (at < line.size() && (isWord(line[at]) || (line[at] == u'.' && at + 1 < line.size() && isDigit(line[at + 1])) ||
               ((line[at] == u'+' || line[at] == u'-') && (line[at - 1] == u'e' || line[at - 1] == u'E') && !(line[start] == u'0' && at > start + 1 && (line[start + 1] | 32) == u'x')))) ++at;
        emit(start, at, Token::Number);
    }

    void word(std::string& previous) {
        const size_t start = at++;
        while (at < line.size() && (isWord(line[at]) || (language.dashedWords && line[at] == u'-' && at + 1 < line.size() && isWord(line[at + 1])))) ++at;
        std::string text;
        for (size_t i = start; i < at; ++i) text += line[i] < 0x80 ? static_cast<char>(line[i]) : '?';
        std::string lookup = text;
        if (language.ignoreCase) std::transform(lookup.begin(), lookup.end(), lookup.begin(), [](unsigned char ch) { return ch >= 'A' && ch <= 'Z' ? ch + 32 : ch; });
        size_t next = at;
        while (next < line.size() && line[next] == u' ') ++next;
        const bool call = next < line.size() && line[next] == u'(';
        const bool member = start > 0 && line[start - 1] == u'.';
        bool caps = text.size() > 1;
        for (char ch : text) if (ch >= 'a' && ch <= 'z') caps = false;
        if (!member && language.constantSet.contains(lookup)) emit(start, at, Token::Constant);
        else if (!member && language.keywordSet.contains(lookup)) emit(start, at, Token::Keyword);
        else if (language.primitiveSet.contains(lookup)) emit(start, at, Token::Type);
        else if (language.name == "CSS" && next < line.size() && line[next] == u':') emit(start, at, Token::Attribute);
        else if (previous == "fun" || previous == "def" || previous == "function" || previous == "fn" || previous == "func") emit(start, at, Token::Function);
        else if (previous == "class" || previous == "interface" || previous == "struct" || previous == "enum" || previous == "object" || previous == "trait") emit(start, at, Token::Type);
        else if (caps && !call) emit(start, at, Token::Constant);
        else if (!language.plainIdentifiers && isUpper(line[start])) emit(start, at, Token::Type);
        else if (call && !language.ignoreCase) emit(start, at, Token::Function);
        else if (!language.plainIdentifiers) emit(start, at, Token::Variable);
        previous = std::move(text);
    }

    void code() {
        std::string previous;
        while (at < line.size()) {
            const char16_t ch = line[at];
            const Mode mode = top(state);
            if (starts(language.open)) {
                const bool doc = language.open == "/*" && at + 2 < line.size() && line[at + 2] == u'*' && !(at + 3 < line.size() && line[at + 3] == u'/');
                state = push(state, doc ? DocBlock : Block);
                const size_t start = at;
                at += language.open.size();
                emit(start, at, doc ? Token::DocComment : Token::Comment);
                return;
            }
            if (starts(language.line) && !(language.line == "#" && language.dollarVariables && at > 0 && line[at - 1] != u' ' && line[at - 1] != u'\t' && line[at - 1] != u';')) {
                const bool doc = language.line == "//" && at + 2 < line.size() && line[at + 2] == u'/';
                comment(at, line.size(), doc ? Token::DocComment : Token::Comment);
                at = line.size();
                return;
            }
            if (language.preprocessor && ch == u'#' && line.find_first_not_of(u" \t") == at) {
                size_t end = at + 1;
                while (end < line.size() && (line[end] == u' ' || isWord(line[end]))) { if (line[end] == u' ' && end > at + 1 && isWord(line[end - 1])) break; ++end; }
                emit(at, end, Token::Preprocessor);
                at = end;
                const size_t open = line.find_first_not_of(u' ', at);
                if (open != std::u16string_view::npos && line[open] == u'<') {
                    const size_t close = line.find(u'>', open);
                    at = close == std::u16string_view::npos ? line.size() : close + 1;
                    emit(open, at, Token::String);
                }
                continue;
            }
            if (language.preprocessor && ch == u'R' && at + 1 < line.size() && line[at + 1] == u'"') {
                emit(at, at + 2, Token::String);
                at += 2;
                state = push(state, RawString);
                return;
            }
            if (ch == u'"' || ch == u'\'' || (ch == u'`' && language.backtick)) {
                const bool triple = at + 2 < line.size() && line[at + 1] == ch && line[at + 2] == ch &&
                    ((ch == u'"' && language.tripleQuotes) || (ch == u'\'' && language.tripleSingle));
                // Em Rust 'a também é um tempo de vida, não um carácter aberto.
                if (ch == u'\'' && language.name == "Rust" && !(at + 2 < line.size() && (line[at + 1] == u'\\' || line[at + 2] == u'\''))) { ++at; continue; }
                const Mode next = ch == u'"' ? (triple ? TripleDouble : Double) : ch == u'`' ? Backtick : triple ? TripleSingle : Single;
                const size_t start = at;
                at += triple ? 3 : 1;
                emit(start, at, next == Single && language.singleQuoteChar ? Token::Character : Token::String);
                state = push(state, next);
                if (at == line.size() && !triple && next != Backtick && !language.multilineStrings) state = pop(state);
                return;
            }
            if (ch == u'{' && mode != None) { state = push(state, Brace); ++at; continue; }
            if (ch == u'}' && mode == Brace) { state = pop(state); ++at; continue; }
            if (ch == u'}' && mode == Interpolation) {
                emit(at, at + 1, Token::Keyword);
                state = pop(state);
                ++at;
                return;
            }
            if (ch == u'@' && language.annotations && at + 1 < line.size() && isWordStart(line[at + 1])) {
                const size_t start = at++;
                while (at < line.size() && (isWord(line[at]) || line[at] == u'.' || (language.dashedWords && line[at] == u'-'))) ++at;
                emit(start, at, Token::Annotation);
                continue;
            }
            if (ch == u'$' && language.dollarVariables) {
                const size_t start = at++;
                if (at < line.size() && (line[at] == u'{' || line[at] == u'(')) {
                    const size_t close = line.find(line[at] == u'{' ? u'}' : u')', at);
                    if (line[at] == u'{' || language.name == "Makefile") at = close == std::u16string_view::npos ? line.size() : close + 1;
                    else continue;
                } else if (at < line.size() && isWord(line[at])) { while (at < line.size() && isWord(line[at])) ++at; }
                else if (at < line.size()) ++at;
                emit(start, at, Token::Variable);
                continue;
            }
            if (language.name == "CSS" && ch == u'#' && at + 1 < line.size() && isWord(line[at + 1])) {
                const size_t start = at++;
                while (at < line.size() && (isWord(line[at]) || line[at] == u'-')) ++at;
                emit(start, at, state == None && line.find(u'{') != std::u16string_view::npos ? Token::Tag : Token::Number);
                continue;
            }
            if (isDigit(ch)) { number(); continue; }
            if (isWordStart(ch)) { word(previous); continue; }
            if (ch != u' ' && ch != u'\t' && ch != u'*' && ch != u'&') previous.clear();
            ++at;
        }
    }

    void markup() {
        while (at < line.size()) {
            const Mode mode = top(state);
            const char16_t ch = line[at];
            if (mode == CData) {
                const size_t close = line.find(u"]]>", at);
                const size_t end = close == std::u16string_view::npos ? line.size() : close + 3;
                emit(at, end, Token::String);
                if (close != std::u16string_view::npos) state = pop(state);
                at = end;
            } else if (mode == XmlTag) {
                if (ch == u'>') { state = pop(state); emit(at, at + 1, Token::Tag); ++at; }
                else if (ch == u'/' || ch == u'?') { emit(at, at + 1, Token::Tag); ++at; }
                else if (ch == u'"' || ch == u'\'') { emit(at, at + 1, Token::String); ++at; state = push(state, ch == u'"' ? XmlDouble : XmlSingle); return; }
                else if (isWordStart(ch)) {
                    const size_t start = at;
                    while (at < line.size() && (isWord(line[at]) || line[at] == u':' || line[at] == u'-' || line[at] == u'.')) ++at;
                    emit(start, at, Token::Attribute);
                } else ++at;
            } else if (starts("<!--")) {
                state = push(state, Block);
                emit(at, at + 4, Token::Comment);
                at += 4;
                return;
            } else if (starts("<![CDATA[")) {
                state = push(state, CData);
            } else if (ch == u'<') {
                const size_t start = at++;
                if (at < line.size() && (line[at] == u'/' || line[at] == u'?' || line[at] == u'!')) ++at;
                while (at < line.size() && (isWord(line[at]) || line[at] == u':' || line[at] == u'-' || line[at] == u'.')) ++at;
                if (at > start + 1) { emit(start, at, Token::Tag); state = push(state, XmlTag); }
            } else if (ch == u'&') {
                const size_t start = at++;
                while (at < line.size() && (isWord(line[at]) || line[at] == u'#')) ++at;
                if (at < line.size() && line[at] == u';') ++at;
                emit(start, at, Token::Constant);
            } else ++at;
        }
    }

    void markdown() {
        const size_t first = line.find_first_not_of(u' ');
        if (first == std::u16string_view::npos) return;
        const bool fence = starts("```", first) || starts("~~~", first);
        if (top(state) == Fence) {
            emit(0, line.size(), fence ? Token::Keyword : Token::String);
            if (fence) state = pop(state);
            return;
        }
        if (fence) { state = push(state, Fence); emit(0, line.size(), Token::Keyword); return; }
        if (line[first] == u'#') { emit(0, line.size(), Token::Keyword); return; }
        if (line[first] == u'>') { emit(0, line.size(), Token::Comment); return; }
        at = first;
        size_t digits = first;
        while (digits < line.size() && isDigit(line[digits])) ++digits;
        if ((line[first] == u'-' || line[first] == u'*' || line[first] == u'+') && first + 1 < line.size() && line[first + 1] == u' ') { emit(first, first + 1, Token::Keyword); at = first + 1; }
        else if (digits > first && digits < line.size() && line[digits] == u'.') { emit(first, digits + 1, Token::Keyword); at = digits + 1; }
        while (at < line.size()) {
            const char16_t ch = line[at];
            if (ch == u'`') {
                const size_t close = line.find(u'`', at + 1);
                if (close == std::u16string_view::npos) return;
                emit(at, close + 1, Token::String);
                at = close + 1;
            } else if (starts("**")) {
                const size_t close = line.find(u"**", at + 2);
                if (close == std::u16string_view::npos) { at += 2; continue; }
                emit(at, close + 2, Token::Type);
                at = close + 2;
            } else if (ch == u'[') {
                const size_t middle = line.find(u"](", at);
                const size_t close = middle == std::u16string_view::npos ? middle : line.find(u')', middle);
                if (close == std::u16string_view::npos) { ++at; continue; }
                emit(at, middle + 1, Token::Function);
                emit(middle + 1, close + 1, Token::Variable);
                at = close + 1;
            } else ++at;
        }
    }

    void data() {
        if (language.name == "Texto") { at = line.size(); return; }
        const size_t first = line.find_first_not_of(u" \t");
        const bool json = language.name == "JSON";
        if (!json && at == 0 && first != std::u16string_view::npos) {
            if (line[first] == u'[' && language.name != "YAML") { emit(first, line.size(), Token::Tag); at = line.size(); return; }
            size_t key = first;
            if (language.name == "YAML" && starts("- ", first)) key = line.find_first_not_of(u' ', first + 1);
            const char16_t separator = language.name == "YAML" ? u':' : u'=';
            if (key < line.size() && (isWord(line[key]) || line[key] == u'.' || line[key] == u'"')) {
                const size_t end = line.find(separator, key);
                if (end != std::u16string_view::npos && (separator == u'=' || end + 1 == line.size() || line[end + 1] == u' ')) { emit(key, end, Token::Attribute); at = end + 1; }
            }
        }
        while (at < line.size()) {
            const char16_t ch = line[at];
            const bool separated = at == 0 || line[at - 1] == u' ' || line[at - 1] == u'\t';
            if (starts(language.line) && (json || separated)) { comment(at, line.size(), Token::Comment); at = line.size(); return; }
            if (language.open.size() && starts(language.open)) return;
            if (ch == u'"' || (ch == u'\'' && separated)) {
                const bool triple = language.tripleQuotes && starts("\"\"\"");
                if (triple) { emit(at, at + 3, Token::String); at += 3; state = push(state, TripleDouble); return; }
                const size_t start = at++;
                while (at < line.size() && line[at] != ch) at += line[at] == u'\\' && ch == u'"' ? 2 : 1;
                at = std::min(line.size(), at + 1);
                const size_t next = line.find_first_not_of(u' ', at);
                emit(start, at, json && next != std::u16string_view::npos && line[next] == u':' ? Token::Attribute : Token::String);
            } else if (isDigit(ch) || (ch == u'-' && at + 1 < line.size() && isDigit(line[at + 1]))) {
                number();
            } else if (isWordStart(ch)) {
                const size_t start = at;
                std::string text;
                while (at < line.size() && (isWord(line[at]) || line[at] == u'-' || line[at] == u'.')) text += static_cast<char>(line[at++]);
                if (language.constantSet.contains(text)) emit(start, at, Token::Constant);
            } else ++at;
        }
    }

    void run() {
        while (true) {
            const Mode mode = top(state);
            if (mode == Block || mode == DocBlock) insideComment();
            else if (mode == Double || mode == Single || mode == TripleDouble || mode == TripleSingle || mode == Backtick || mode == XmlDouble || mode == XmlSingle) insideString();
            else if (mode == RawString) {
                const size_t close = line.find(u")\"", at);
                const size_t end = close == std::u16string_view::npos ? line.size() : close + 2;
                emit(at, end, Token::String);
                at = end;
                if (close != std::u16string_view::npos) state = pop(state);
            }
            else if (language.family == Family::Markup) markup();
            else if (language.family == Family::Markdown) { markdown(); return; }
            else if (language.family == Family::Data) data();
            else code();
            if (at >= line.size()) return;
        }
    }
};

}  // namespace

const Language& languageFor(std::string_view fileName) {
    std::string name(fileName.substr(fileName.find_last_of('/') + 1));
    std::transform(name.begin(), name.end(), name.begin(), [](unsigned char ch) { return static_cast<char>(ch >= 'A' && ch <= 'Z' ? ch + 32 : ch); });
    const size_t dot = name.find_last_of('.');
    const std::string extension = dot == std::string::npos ? std::string() : name.substr(dot + 1);
    const Language* byExtension = nullptr;
    for (const Language& language : languages()) {
        bool exact = false;
        split(language.extensions, [&](std::string_view candidate) {
            if (candidate == name) exact = true;
            if (candidate == extension && !byExtension) byExtension = &language;
        });
        if (exact) return language;
    }
    return byExtension ? *byExtension : languages().front();
}

LineState highlight(const Language& language, std::u16string_view line, LineState state, std::vector<Span>& out) {
    out.clear();
    // Uma linha gigante (ficheiro minificado) não pode bloquear o editor.
    if (line.size() > 20'000) return state;
    Lexer lexer{language, line, out, 0, state};
    lexer.run();
    return lexer.state;
}

std::string_view languageName(const Language& language) { return language.name; }
std::string_view lineComment(const Language& language) { return language.line; }
std::string_view blockCommentOpen(const Language& language) { return language.open; }
std::string_view blockCommentClose(const Language& language) { return language.close; }
std::string_view keywords(const Language& language) { return language.words; }
std::string_view libraryTypes(const Language& language) { return language.types; }
std::string_view libraryMembers(const Language& language) { return language.members; }
const std::vector<Snippet>& snippets(const Language& language) { return language.snippets; }

}  // namespace amatch::editor
