package com.amatchstudio.code.ide

internal enum class CodeTokenKind { KEYWORD, STRING, COMMENT, NUMBER, TYPE, FUNCTION, ANNOTATION, LITERAL, PROPERTY, ATTRIBUTE, TAG, MACRO, OPERATOR }
internal data class CodeToken(val start: Int, val end: Int, val kind: CodeTokenKind)

/**
 * Lexer offline do editor. A análise é independente do Android; a View aplica os intervalos
 * no thread principal. O modo CMake reconhece comandos, argumentos, variáveis, bracket
 * arguments/comments e generator expressions aninhadas.
 */
internal object CodeSyntaxEngine {
    private fun words(s: String) = s.trim().split(Regex("\\s+")).filter(String::isNotBlank).toSet()

    private val keywords = mapOf(
        "kotlin" to words("abstract actual annotation as break by catch class companion const constructor continue data do else enum expect external false final finally for fun if import in infix init inline inner interface internal is lateinit noinline object open operator out override package private protected public reified return sealed super suspend tailrec this throw true try typealias val var vararg when while"),
        "java" to words("abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while record sealed permits var yield"),
        "c" to words("auto break case char const continue default do double else enum extern float for goto if inline int long register restrict return short signed sizeof static struct switch typedef union unsigned void volatile while _Alignas _Alignof _Atomic _Bool _Complex _Generic _Imaginary _Noreturn _Static_assert _Thread_local"),
        "cpp" to words("alignas alignof and asm auto bitand bitor bool break case catch char char8_t char16_t char32_t class compl concept const consteval constexpr constinit const_cast continue co_await co_return co_yield decltype default delete do double dynamic_cast else enum explicit export extern false final float for friend goto if import inline int long module mutable namespace new noexcept not not_eq nullptr operator or or_eq override private protected public reinterpret_cast requires return short signed sizeof static static_assert static_cast struct switch template this thread_local throw true try typedef typeid typename union unsigned using virtual void volatile wchar_t while xor xor_eq"),
        "javascript" to words("as async await break case catch class const continue debugger default delete do else export extends false finally for from function get if import in instanceof let new null of return set static super switch this throw true try typeof undefined var void while with yield"),
        "typescript" to words("abstract any as asserts async await bigint boolean break case catch class const constructor continue declare default delete do else enum export extends false finally for from function get if implements import infer in instanceof interface is keyof let module namespace never new null number object of override package private protected public readonly require return satisfies set static string super switch symbol this throw true try type typeof undefined unique unknown var void while with yield"),
        "python" to words("False None True and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield match case"),
        "rust" to words("as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod move mut pub ref return self Self static struct super trait true type unsafe use where while"),
        "go" to words("break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var false iota nil true"),
        "swift" to words("associatedtype class deinit enum extension fileprivate func import init inout internal let open operator private protocol public rethrows static struct subscript typealias var break case continue default defer do else fallthrough for guard if in repeat return throw switch where while as catch false is nil super self Self true try throws async await actor nonisolated some any"),
        "csharp" to words("abstract as async await base bool break byte case catch char checked class const continue decimal default delegate do double else enum event explicit extern false finally fixed float for foreach goto if implicit in int interface internal is lock long namespace new null object operator out override params private protected public readonly ref return sbyte sealed short sizeof stackalloc static string struct switch this throw true try typeof uint ulong unchecked unsafe ushort using var virtual void volatile while record required init get set partial yield"),
        "php" to words("abstract and array as break callable case catch class clone const continue declare default die do echo else elseif empty endfor endforeach endif endswitch endwhile eval exit extends final finally for foreach function global if implements include include_once instanceof interface isset list namespace new or print private protected public require require_once return static switch throw trait true try unset use var while yield"),
        "ruby" to words("alias and BEGIN begin break case class def defined do else elsif END end ensure false for if in module next nil not or redo rescue retry return self super then true undef unless until when while yield"),
        "dart" to words("abstract as assert async await break case catch class const continue covariant default deferred do dynamic else enum export extends extension external factory false final finally for Function get hide if implements import in interface is late library mixin new null on operator part required rethrow return sealed set show static super switch sync this throw true try typedef var void while with yield"),
        "sql" to words("add all alter and any as asc between by case cast check column commit constraint create cross current_date database default delete desc distinct drop else end except exists false foreign from full group having if in index inner insert intersect into is join key left like limit not null offset on or order outer primary references right rollback select set table then true union unique update using values view when where"),
        "lua" to words("and break do else elseif end false for function goto if in local nil not or repeat return then true until while"),
        "shell" to words("case coproc do done elif else esac export fi for function if in local readonly return select set shift then time trap typeset until unset wait while"),
        "groovy" to words("as assert break case catch class const continue def default do else enum extends false finally for if implements import in instanceof interface new null package private protected public return static super switch this throw throws trait try true while void"),
        "scala" to words("abstract case catch class def do else extends false final finally for if implicit import lazy match new null object override package private protected return sealed super this throw trait try true type val var while with yield"),
        "haskell" to words("case class data default deriving do else foreign if import in infix infixl infixr instance let module newtype of then type where"),
        "elixir" to words("after alias and catch do else end fn for if import in nil not or quote raise receive rescue try unless unquote use when with true false"),
        "powershell" to words("begin break catch class continue data define do dynamicparam else elseif end exit filter finally for foreach from function hidden if in param process return static switch throw trap try until using var while workflow"),
        "zig" to words("addrspace align allowzero and anyframe anytype asm async await break callconv catch comptime const continue defer else enum errdefer error export extern fn for if inline linksection noalias nosuspend opaque or orelse packed pub resume return struct suspend switch test threadlocal try union unreachable usingnamespace var volatile while"),
        "graphql" to words("query mutation subscription fragment on scalar type interface union enum input extend directive schema implements repeatable"),
        "protobuf" to words("syntax package import option message enum service rpc returns stream reserved extensions to"),
        "objective-c" to words("autoreleasepool bycopy byref class dynamic encode end getter implementation in inout interface nonnull nullable null_resettable oneway optional out property protocol required retain self selector setter strong synthesize synchronized unsafe_unretained weak id nil YES NO"),
        "perl" to words("and cmp continue do else elsif eq exp for foreach ge gt if last le lt m my ne next no not or our package q qq qr qw qx redo ref require return s state sub tr unless until use utime while xor"),
        "erlang" to words("after begin case catch cond end fun if let of query receive try when"),
        "hcl" to words("dynamic for_each count depends_on lifecycle moved output provider required_providers required_version resource terraform variable data module locals locals_each"),
        "nix" to words("assert else false if in inherit let null or rec then true with"),
        "elm" to words("alias as case exposing if else import in let module of port then type"),
        "ada" to words("abort abs abstract accept access aliased all and array at begin body case constant declare delay delta digits do else elsif end entry exception exit for function generic goto if in interface is limited loop mod new not null of or others out overriding package pragma private procedure protected raise range record rem renames requeue return reverse select separate subtype synchronized tagged task terminate then type until use when while with xor"),
        "prolog" to words("dynamic discontiguous initialization meta_predicate module multifile op set_prolog_flag thread_local"),
        "matlab" to words("break case catch classdef continue else elseif end for function global if otherwise parfor persistent return spmd switch try while"),
        "julia" to words("abstract baremodule begin break catch const continue do else elseif end export false finally for function global if import let local macro module mutable primitive quote return struct true try using where while"),
        "dockerfile" to words("add arg cmd copy entrypoint env expose from healthcheck label maintainer onbuild run shell stopsignal user volume workdir"),
        "make" to words("define endef ifeq ifneq ifdef ifndef else endif include -include sinclude override export unexport private vpath"),
        "assembly" to words("section global extern db dw dd dq resb resw resd resq mov lea push pop call ret jmp cmp test add sub mul div inc dec and or xor not shl shr nop syscall"),
        "r" to words("break else for function if in next repeat while"),
    )

    private val types = mapOf(
        "c" to words("size_t ptrdiff_t int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t wchar_t"),
        "objective-c" to words("BOOL Boolean CGFloat NSInteger NSUInteger NSNumber NSString NSObject NSArray NSDictionary NSSet NSData NSDate NSURL NSError id SEL Class IMP"),
        "assembly" to words("byte word dword qword xmmword ymmword zmmword"),
        "kotlin" to words("Any Array Boolean Byte Char Double Float Int List Long Map Nothing Number Pair Sequence Set Short String Triple Unit UByte UInt ULong UShort"),
        "java" to words("Boolean Byte Character Class Double Float Integer Long Object Short String Void Number BigDecimal BigInteger List Map Set Optional"),
        "cpp" to words("bool char char8_t char16_t char32_t double float int long short signed unsigned void wchar_t size_t string vector map set unordered_map unordered_set unique_ptr shared_ptr optional variant span"),
        "python" to words("bool bytes complex dict float frozenset int list object set str tuple type"),
        "rust" to words("bool char f32 f64 i8 i16 i32 i64 i128 isize str String u8 u16 u32 u64 u128 usize Vec Option Result Box"),
        "go" to words("bool byte complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint uint8 uint16 uint32 uint64 uintptr"),
        "typescript" to words("Array BigInt Boolean Date Map Number Object Promise Record Set String Symbol undefined unknown void"),
        "javascript" to words("Array BigInt Boolean Date Map Number Object Promise Set String Symbol"),
        "csharp" to words("bool byte char decimal double float int long object sbyte short string uint ulong ushort void Task List Dictionary"),
        "swift" to words("Array Bool Character Dictionary Double Float Int Optional Set String UInt"),
        "dart" to words("bool double int num Object String dynamic List Map Set Future Stream"),
    )

    private val cmakeCommands = words("""
        if elseif else endif foreach endforeach while endwhile function endfunction macro endmacro block endblock
        add_compile_definitions add_compile_options add_custom_command add_custom_target add_definitions add_dependencies
        add_executable add_library add_link_options add_link_directories add_subdirectory add_test aux_source_directory
        block build_command cmake_file_api cmake_host_system_information cmake_language cmake_minimum_required
        cmake_parse_arguments cmake_path cmake_policy configure_file create_test_sourcelist define_property enable_language
        enable_testing exec_program execute_process export file find_file find_library find_package find_path find_program
        get_cmake_property get_directory_property get_filename_component get_property get_source_file_property get_target_property
        get_test_property include include_guard include_directories include_external_msproject include_regular_expression
        install link_directories link_libraries load_cache load_command macro make_directory mark_as_advanced math message
        option project qt_wrap_cpp qt_wrap_ui remove remove_definitions return separate_arguments set set_directory_properties
        set_property set_source_files_properties set_target_properties set_tests_properties site_name source_group string
        subdirs target_compile_definitions target_compile_features target_compile_options target_include_directories
        target_link_directories target_link_libraries target_link_options target_precompile_headers target_sources try_compile
        try_run unset
        add_custom_rule cmake_diagnostic cmake_pkg_config cmake_instrumentation discover_tests variable_watch list
        ctest_build ctest_configure ctest_coverage ctest_empty_binary_directory ctest_memcheck ctest_read_custom_files
        ctest_run_script ctest_sleep ctest_start ctest_submit ctest_test ctest_update ctest_upload
        build_name exec_program export_library_dependencies install_files install_programs install_targets load_command
        make_directory output_required_files qt_wrap_cpp qt_wrap_ui remove subdir_depends subdirs use_mangled_mesa
        utility_source variable_requires write_file
    """.trimIndent())
    private val cmakeArguments = words("""
        PUBLIC PRIVATE INTERFACE SHARED STATIC MODULE OBJECT EXECUTABLE IMPORTED ALIAS EXCLUDE_FROM_ALL SYSTEM BEFORE AFTER
        APPEND APPEND_STRING PREPEND PREPEND_STRING CACHE FORCE BOOL STRING PATH FILEPATH INTERNAL ON OFF TRUE FALSE YES NO
        IGNORE NOTFOUND REQUIRED QUIET CONFIG COMPONENTS OPTIONAL GLOBAL DIRECTORY FATAL_ERROR SEND_ERROR WARNING AUTHOR_WARNING
        STATUS VERBOSE DEBUG TRACE COMMAND CONFIGURE_DEPENDS GENERATED HEADER_FILE_ONLY LANGUAGE LOCATION OUTPUT_NAME PREFIX
        SUFFIX VERSION SOVERSION LANGUAGES DESCRIPTION HOMEPAGE_URL IMPORTED_CONFIGURATIONS
        BUILD_INTERFACE INSTALL_INTERFACE BUILD_SHARED_LIBS C CXX OBJC OBJCXX ASM CUDA
        PATHS HINTS NAMES NAMES_PER_DIR NO_DEFAULT_PATH NO_CMAKE_PATH NO_CMAKE_ENVIRONMENT_PATH
        NO_SYSTEM_ENVIRONMENT_PATH NO_CMAKE_PACKAGE_REGISTRY NO_CMAKE_SYSTEM_PATH NO_CMAKE_INSTALL_PREFIX
        NO_CMAKE_FIND_ROOT_PATH ONLY_CMAKE_FIND_ROOT_PATH NO_POLICY_SCOPE NO_SOURCE_PERMISSIONS
        FILE_PERMISSIONS DIRECTORY_PERMISSIONS USE_SOURCE_PERMISSIONS OUTPUT_VARIABLE RESULT_VARIABLE
        ERROR_VARIABLE WORKING_DIRECTORY TIMEOUT INPUT_FILE OUTPUT_FILE ERROR_FILE COMMAND_ECHO
        PRE_BUILD PRE_LINK POST_BUILD TARGET_FILE TARGET_LINKER_FILE TARGET_SONAME_FILE TARGET_PDB_FILE
        BUNDLE DESTINATION COMPONENT PERMISSIONS RENAME OPTIONAL EXCLUDE_FROM_ALL
    """.trimIndent())
    private val cmakeOperators = words("AND OR NOT XOR STREQUAL STRLESS STRGREATER STRLESS_EQUAL STRGREATER_EQUAL EQUAL LESS GREATER LESS_EQUAL GREATER_EQUAL VERSION_EQUAL VERSION_LESS VERSION_GREATER VERSION_LESS_EQUAL VERSION_GREATER_EQUAL MATCHES IN_LIST IS_DEFINED IS_READABLE IS_WRITABLE IS_EXECUTABLE EXISTS COMMAND DEFINED POLICY TARGET TEST MODULE PROGRAM HOST_PATH PATH_EQUAL")
    private val cmakeFlowKeywords = words("IF ELSEIF ELSE ENDIF FOREACH ENDFOREACH WHILE ENDWHILE FUNCTION ENDFUNCTION MACRO ENDMACRO BLOCK ENDBLOCK BREAK CONTINUE RETURN")
    private val cmakeBooleanValues = words("TRUE FALSE ON OFF YES NO IGNORE NOTFOUND")
    private val booleanLiterals = words("true false null none nil undefined nan inf iota")

    private val hashComments = setOf("python", "shell", "yaml", "toml", "properties", "cmake", "ruby", "perl", "r", "make", "dockerfile", "hcl", "powershell", "nix", "elixir", "graphql")
    private val dashComments = setOf("sql", "lua", "haskell", "elm", "ada", "applescript")
    private val slashComments = setOf("kotlin", "java", "c", "cpp", "objective-c", "javascript", "typescript", "go", "rust", "swift", "csharp", "php", "dart", "groovy", "scala", "zig", "protobuf", "hcl", "jsonc", "scss", "less")
    private val percentComments = setOf("prolog", "matlab", "erlang", "tex")

    fun languageId(fileName: String): String {
        val name = fileName.substringAfterLast('/').substringAfterLast('\\')
        val lower = name.lowercase()
        if (lower == "cmakelists.txt" || lower.endsWith(".cmake") || lower.endsWith(".cmake.in")) return "cmake"
        if (lower == "dockerfile" || lower.startsWith("dockerfile.")) return "dockerfile"
        if (lower == "makefile" || lower == "gnumakefile" || lower.endsWith(".mk") || lower.endsWith(".mak")) return "make"
        if (lower.endsWith(".gradle.kts")) return "kotlin"
        if (lower.endsWith(".gradle")) return "groovy"
        return when (lower.substringAfterLast('.', "")) {
            "kt", "kts" -> "kotlin"; "java" -> "java"; "c", "h" -> "c"
            "cc", "cpp", "cxx", "c++", "hh", "hpp", "hxx", "ipp", "tpp", "inl" -> "cpp"
            "js", "jsx", "mjs", "cjs" -> "javascript"; "ts", "tsx", "mts", "cts" -> "typescript"
            "py", "pyi" -> "python"; "rs" -> "rust"; "go" -> "go"; "swift" -> "swift"; "cs" -> "csharp"
            "php", "phtml" -> "php"; "rb", "rake", "gemspec" -> "ruby"; "dart" -> "dart"; "sql" -> "sql"
            "lua" -> "lua"; "sh", "bash", "zsh", "fish" -> "shell"; "yaml", "yml" -> "yaml"; "toml" -> "toml"
            "jsonc" -> "jsonc"; "json", "ndjson", "ipynb" -> "json"
            "xml", "html", "htm", "xhtml", "svg", "vue", "svelte" -> "markup"
            "css", "scss", "sass", "less" -> "css"; "properties", "ini", "cfg", "conf" -> "properties"
            "md", "markdown", "mdx" -> "markdown"; "proto" -> "protobuf"; "graphql", "gql" -> "graphql"
            "scala", "sc" -> "scala"; "hs", "lhs" -> "haskell"; "ex", "exs" -> "elixir"; "erl", "hrl" -> "erlang"
            "pl", "pm" -> "perl"; "ps1", "psm1", "psd1" -> "powershell"; "zig" -> "zig"; "jl" -> "julia"
            "m", "mm" -> "objective-c"; "s", "asm" -> "assembly"; "r" -> "r"; "tf", "hcl" -> "hcl"
            "nix" -> "nix"; "tex", "latex" -> "tex"; "elm" -> "elm"; "adb", "ads" -> "ada"
            "pro" -> "prolog"; "mat" -> "matlab"; "txt", "log" -> "plain"; else -> "plain"
        }
    }

    fun lineComment(fileName: String): String {
        val id = languageId(fileName)
        val extension = fileName.substringAfterLast('.', "").lowercase()
        if (id == "css") return if (extension in setOf("scss", "sass", "less")) "//" else ""
        return when (id) {
            "python", "shell", "yaml", "toml", "properties", "cmake", "ruby", "perl", "r", "make", "dockerfile", "hcl", "powershell", "nix", "elixir", "graphql" -> "#"
            "sql", "lua", "haskell", "elm", "ada", "applescript" -> "--"
            "prolog", "matlab", "erlang", "tex" -> "%"
            "assembly" -> ";"
            "markup", "markdown", "json", "plain" -> ""
            else -> "//"
        }
    }

    fun blockComments(fileName: String): Pair<String, String> = when (languageId(fileName)) {
        "markup", "markdown" -> "<!--" to "-->"
        "kotlin", "java", "c", "cpp", "objective-c", "javascript", "typescript", "go", "rust", "swift", "csharp", "php", "dart", "sql", "css", "groovy", "scala", "zig", "graphql", "protobuf", "hcl", "nix", "jsonc" -> "/*" to "*/"
        else -> "" to ""
    }

    /** Recuo CMake considerando blocos de controle e o próximo terminador já existente. */
    fun cmakeIndent(currentLine: String, nextLine: String, currentIndent: String, tabSize: Int): String {
        val line = currentLine.trimStart().trimEnd()
        val unit = " ".repeat(tabSize.coerceIn(1, 8))
        val opens = Regex("^(if|elseif|else|foreach|while|function|macro|block)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(line)
        val closes = Regex("^(endif|endforeach|endwhile|endfunction|endmacro|endblock)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(line)
        val nextIsCloser = Regex("^\\s*(endif|endforeach|endwhile|endfunction|endmacro|endblock)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(nextLine)
        return when {
            closes -> currentIndent.dropLast(minOf(unit.length, currentIndent.length))
            opens -> currentIndent + unit
            nextIsCloser -> currentIndent
            else -> currentIndent
        }
    }

    fun completionWords(fileName: String): Set<String> = buildSet {
        val id = languageId(fileName)
        addAll(keywords[id].orEmpty()); addAll(types[id].orEmpty())
        if (id == "cmake") {
            addAll(cmakeCommands); addAll(cmakeArguments); addAll(cmakeOperators)
            addAll(words("""
                CMAKE_BUILD_TYPE CMAKE_CONFIGURATION_TYPES CMAKE_CXX_STANDARD CMAKE_CXX_STANDARD_REQUIRED
                CMAKE_CXX_EXTENSIONS CMAKE_CXX_COMPILER CMAKE_C_COMPILER CMAKE_CXX_FLAGS CMAKE_C_FLAGS
                CMAKE_CURRENT_BINARY_DIR CMAKE_CURRENT_SOURCE_DIR CMAKE_CURRENT_LIST_DIR CMAKE_CURRENT_LIST_FILE
                CMAKE_CURRENT_LIST_LINE CMAKE_CURRENT_FUNCTION CMAKE_CURRENT_FUNCTION_LIST_DIR CMAKE_CURRENT_FUNCTION_LIST_FILE
                CMAKE_CURRENT_FUNCTION_LIST_LINE CMAKE_GENERATOR CMAKE_MAKE_PROGRAM CMAKE_INSTALL_PREFIX
                CMAKE_MODULE_PATH CMAKE_PROJECT_NAME CMAKE_SOURCE_DIR CMAKE_BINARY_DIR CMAKE_RUNTIME_OUTPUT_DIRECTORY
                CMAKE_LIBRARY_OUTPUT_DIRECTORY CMAKE_ARCHIVE_OUTPUT_DIRECTORY CMAKE_ANDROID_ARCH_ABI
                CMAKE_ANDROID_NDK CMAKE_ANDROID_STL_TYPE CMAKE_SYSTEM_NAME CMAKE_SYSTEM_PROCESSOR
                CMAKE_SYSTEM_VERSION CMAKE_CXX_COMPILER_ID CMAKE_C_COMPILER_ID CMAKE_TOOLCHAIN_FILE
                PROJECT_NAME PROJECT_VERSION PROJECT_VERSION_MAJOR PROJECT_VERSION_MINOR PROJECT_VERSION_PATCH
                PROJECT_BINARY_DIR PROJECT_SOURCE_DIR PROJECT_IS_TOP_LEVEL BUILD_SHARED_LIBS WIN32 UNIX ANDROID APPLE MSVC
            """.trimIndent()))
        }
    }

    fun tokenize(fileName: String, source: String): List<CodeToken> {
        if (source.isEmpty()) return emptyList()
        val lang = languageId(fileName)
        if (lang == "plain") return emptyList()
        val extension = fileName.substringAfterLast('.', "").lowercase()
        val isJsx = (lang == "javascript" && extension == "jsx") || (lang == "typescript" && extension == "tsx")
        val result = ArrayList<CodeToken>(source.length / 24)
        var i = 0
        while (i < source.length) {
            if (Thread.currentThread().isInterrupted) return emptyList()
            val ch = source[i]
            if (ch.isWhitespace()) { i++; continue }

            if (lang in setOf("markup", "markdown") && source.startsWith("<!--", i)) {
                val close = source.indexOf("-->", i + 4); val end = if (close < 0) source.length else close + 3
                add(result, i, end, CodeTokenKind.COMMENT); i = end; continue
            }
            if (lang == "markdown" && source.startsWith("```", i) && isLineStart(source, i)) {
                val headerEnd = lineEnd(source, i)
                val language = source.substring(i + 3, headerEnd).trim().substringBefore(' ').lowercase()
                val codeStart = if (headerEnd < source.length) headerEnd + 1 else headerEnd
                var closeStart = source.indexOf("```", codeStart)
                while (closeStart >= 0) {
                    val closeLineStart = source.lastIndexOf('\n', (closeStart - 1).coerceAtLeast(0)) + 1
                    if (source.substring(closeLineStart, closeStart).isBlank()) break
                    closeStart = source.indexOf("```", closeStart + 3)
                }
                val codeEnd = if (closeStart < 0) source.length else closeStart
                add(result, i, headerEnd, CodeTokenKind.MACRO)
                val nestedFile = markdownFenceFile(language)
                if (nestedFile != null && language != "markdown" && codeEnd > codeStart) {
                    val nestedTokens = tokenize(nestedFile, source.substring(codeStart, codeEnd))
                    nestedTokens.forEach { add(result, codeStart + it.start, codeStart + it.end, it.kind) }
                } else if (codeEnd > codeStart) {
                    add(result, codeStart, codeEnd, CodeTokenKind.STRING)
                }
                if (closeStart >= 0) {
                    val closeEnd = lineEnd(source, closeStart)
                    add(result, closeStart, closeEnd, CodeTokenKind.MACRO)
                    i = closeEnd
                } else {
                    i = source.length
                }
                continue
            }
            if (lang == "markdown" && ch.code == 96) {
                val end = scanQuoted(source, i, 96.toChar())
                add(result, i, end, CodeTokenKind.STRING); i = end; continue
            }
            if (lang == "markdown" && ch == '#' && isLineStart(source, i)) {
                val end = lineEnd(source, i)
                val heading = source.substring(i, end)
                val markerCount = heading.takeWhile { it == '#' }.length
                if (markerCount in 1..6 && (heading.length == markerCount || heading.getOrNull(markerCount)?.isWhitespace() == true)) {
                    add(result, i, end, CodeTokenKind.TAG); i = end; continue
                }
            }
            if ((lang == "markup" || isJsx) && ch == '<' && looksLikeTag(source, i)) {
                i = scanTag(source, i, result); continue
            }
            if (lang == "cmake" && ch == '#' && source.getOrNull(i + 1) == '[') {
                val bracket = bracketAt(source, i + 1)
                if (bracket != null) {
                    val close = source.indexOf(bracket.second, bracket.first); val end = if (close < 0) source.length else close + bracket.second.length
                    add(result, i, end, CodeTokenKind.COMMENT); i = end; continue
                }
            }
            if (lang == "cmake" && ch == '[') {
                val bracket = bracketAt(source, i)
                if (bracket != null) {
                    val close = source.indexOf(bracket.second, bracket.first); val end = if (close < 0) source.length else close + bracket.second.length
                    add(result, i, end, CodeTokenKind.STRING); i = end; continue
                }
            }
            if (lang == "cmake" && source.startsWith("\$<", i)) {
                val end = scanGeneratorExpression(source, i); add(result, i, end, CodeTokenKind.MACRO); i = end; continue
            }
            if (lang == "cmake" && ch == '$' && (source.startsWith("\${", i) || source.startsWith("\$ENV{", i) || source.startsWith("\$CACHE{", i))) {
                val open = source.indexOf('{', i); val end = scanBrace(source, open)
                add(result, i, end, CodeTokenKind.PROPERTY); i = end; continue
            }
            if (lang == "cmake" && ch == '@') {
                val close = source.indexOf('@', i + 1)
                if (close > i + 1 && source.substring(i + 1, close).all { it.isLetterOrDigit() || it == '_' }) {
                    add(result, i, close + 1, CodeTokenKind.PROPERTY); i = close + 1; continue
                }
            }
            if (lang in setOf("c", "cpp", "objective-c") && ch == '#' && isLineStart(source, i)) {
                var p = i + 1; while (p < source.length && source[p].isWhitespace() && source[p] != '\n') p++
                val begin = p; while (p < source.length && (source[p].isLetterOrDigit() || source[p] == '_')) p++
                if (p > begin) { add(result, i, p, CodeTokenKind.MACRO); i = p; continue }
            }
            if (lang == "lua" && source.startsWith("--[", i)) {
                val bracket = bracketAt(source, i + 2)
                if (bracket != null) {
                    val close = source.indexOf(bracket.second, bracket.first); val end = if (close < 0) source.length else close + bracket.second.length
                    add(result, i, end, CodeTokenKind.COMMENT); i = end; continue
                }
            }
            if (isLineComment(source, i, lang, extension)) {
                val end = lineEnd(source, i); add(result, i, end, CodeTokenKind.COMMENT); i = end; continue
            }
            if (source.startsWith("/*", i)) {
                val end = scanBlockComment(source, i, lang == "rust" || lang == "kotlin")
                add(result, i, end, CodeTokenKind.COMMENT); i = end; continue
            }
            if (lang == "cpp" && source.startsWith("R\"", i)) {
                val end = scanCppRawString(source, i)
                if (end > i) { add(result, i, end, CodeTokenKind.STRING); i = end; continue }
            }
            if (lang == "rust" && ch == 'r') {
                val end = scanRustRawString(source, i)
                if (end > i) { add(result, i, end, CodeTokenKind.STRING); i = end; continue }
            }
            if (ch == '"' || ch == '\'' || (ch.code == 96 && lang in setOf("javascript", "typescript", "groovy"))) {
                val end = scanString(source, i, lang)
                val after = nextNonWhitespace(source, end)
                val kind = if (lang in setOf("json", "jsonc", "yaml", "toml", "properties") && source.getOrNull(after) in setOf(':', '=')) CodeTokenKind.PROPERTY else CodeTokenKind.STRING
                add(result, i, end, kind); i = end; continue
            }
            if (lang == "tex" && ch == '\\') {
                var end = i + 1
                while (end < source.length && source[end].isLetter()) end++
                if (end == i + 1 && end < source.length) end++
                add(result, i, end, CodeTokenKind.MACRO); i = end; continue
            }
            if (lang in setOf("python", "shell", "powershell") && ch == '@' && source.getOrNull(i + 1)?.let(::isIdentStart) == true) {
                var end = i + 2; while (end < source.length && isIdentPart(source[end])) end++
                add(result, i, end, CodeTokenKind.ANNOTATION); i = end; continue
            }
            if (ch.isDigit() || (ch == '.' && source.getOrNull(i + 1)?.isDigit() == true)) {
                val end = scanNumber(source, i); add(result, i, end, CodeTokenKind.NUMBER); i = end; continue
            }
            if (isIdentStart(ch)) {
                var end = i + 1; while (end < source.length && isIdentPart(source[end])) end++
                val word = source.substring(i, end); val next = nextNonWhitespace(source, end)
                val kind = if (lang == "markdown") null
                    else classify(lang, word, source.getOrNull(next), previousNonWhitespace(source, i - 1))
                if (kind != null) add(result, i, end, kind)
                i = end; continue
            }
            if (ch in "+-*/%=!<>:&|^~?.") {
                var end = i + 1
                if (end < source.length && source.substring(i, end + 1) in TWO_CHAR) end++
                if (end < source.length && source.substring(i, end + 1) in THREE_CHAR) end++
                add(result, i, end, CodeTokenKind.OPERATOR); i = end; continue
            }
            i++
        }
        return result
    }

    private fun classify(lang: String, word: String, next: Char?, previous: Char?): CodeTokenKind? {
        val lower = word.lowercase()
        if (lang == "cmake") {
            if (word.uppercase() in cmakeFlowKeywords) return CodeTokenKind.KEYWORD
            if (lower in cmakeCommands && next == '(') return CodeTokenKind.FUNCTION
            if (lower in cmakeOperators) return CodeTokenKind.KEYWORD
            if (word.uppercase() in cmakeArguments || lower in cmakeBooleanValues) return CodeTokenKind.LITERAL
            if (word.startsWith("CMAKE_", true) || word.startsWith("PROJECT_", true) || word in setOf("BUILD_SHARED_LIBS", "WIN32", "UNIX", "ANDROID", "APPLE", "MSVC")) return CodeTokenKind.PROPERTY
            if (next == '(') return CodeTokenKind.FUNCTION
            if (word.firstOrNull()?.isUpperCase() == true && word.length > 1) return CodeTokenKind.TYPE
            return null
        }
        if (lower in booleanLiterals) return CodeTokenKind.LITERAL
        if (word in keywords[lang].orEmpty() || lower in keywords[lang].orEmpty()) return CodeTokenKind.KEYWORD
        if (word in types[lang].orEmpty() || lower in types[lang].orEmpty()) return CodeTokenKind.TYPE
        if (lang == "css" && next == ':') return CodeTokenKind.PROPERTY
        if (lang in setOf("yaml", "toml", "properties", "hcl") && next in setOf(':', '=')) return CodeTokenKind.PROPERTY
        if (lang in setOf("sql", "graphql") && word.uppercase() == word && word.length > 1) return CodeTokenKind.KEYWORD
        if (next == '(') return CodeTokenKind.FUNCTION
        if (previous == '.' || (previous == ':' && lang in setOf("rust", "kotlin", "swift"))) return CodeTokenKind.PROPERTY
        if (word.length > 1 && word.first().isUpperCase()) return CodeTokenKind.TYPE
        return null
    }

    private fun markdownFenceFile(language: String): String? = when (language) {
        "kt", "kotlin" -> "snippet.kt"
        "kts", "gradle-kotlin" -> "build.gradle.kts"
        "java" -> "Snippet.java"
        "c" -> "snippet.c"
        "cpp", "c++", "cxx" -> "snippet.cpp"
        "cmake" -> "CMakeLists.txt"
        "js", "javascript", "jsx" -> "snippet.jsx"
        "ts", "typescript", "tsx" -> "snippet.tsx"
        "py", "python" -> "snippet.py"
        "rs", "rust" -> "snippet.rs"
        "go" -> "snippet.go"
        "swift" -> "snippet.swift"
        "cs", "csharp" -> "snippet.cs"
        "php" -> "snippet.php"
        "rb", "ruby" -> "snippet.rb"
        "dart" -> "snippet.dart"
        "sql" -> "snippet.sql"
        "sh", "bash", "shell" -> "snippet.sh"
        "json", "jsonc" -> "snippet.json"
        "xml", "html", "svg" -> "snippet.xml"
        "yaml", "yml" -> "snippet.yaml"
        "toml" -> "snippet.toml"
        "css", "scss", "less" -> "snippet.css"
        "dockerfile", "docker" -> "Dockerfile"
        "make", "makefile" -> "Makefile"
        "graphql", "gql" -> "snippet.graphql"
        "proto", "protobuf" -> "snippet.proto"
        "hcl", "terraform" -> "snippet.tf"
        "zig" -> "snippet.zig"
        else -> null
    }

    private fun scanTag(s: String, start: Int, out: MutableList<CodeToken>): Int {
        var i = start + 1; add(out, start, i, CodeTokenKind.OPERATOR)
        if (s.getOrNull(i) == '/') { add(out, i, i + 1, CodeTokenKind.OPERATOR); i++ }
        if (s.getOrNull(i) == '!' || s.getOrNull(i) == '?') {
            val p = i; while (i < s.length && !s[i].isWhitespace() && s[i] != '>') i++
            add(out, p, i, CodeTokenKind.MACRO)
        } else {
            val p = i; while (i < s.length && (isIdentPart(s[i]) || s[i] in ":-.")) i++
            if (i > p) add(out, p, i, CodeTokenKind.TAG)
        }
        while (i < s.length && s[i] != '>') {
            if (s[i].isWhitespace()) { i++; continue }
            if (s[i] == '"' || s[i] == '\'') { val end = scanQuoted(s, i, s[i]); add(out, i, end, CodeTokenKind.STRING); i = end; continue }
            if (s[i] == '=' || s[i] == '/') { add(out, i, i + 1, CodeTokenKind.OPERATOR); i++; continue }
            val p = i; while (i < s.length && !s[i].isWhitespace() && s[i] !in "=>/") i++
            if (i > p) add(out, p, i, CodeTokenKind.ATTRIBUTE) else i++
        }
        if (i < s.length) { add(out, i, i + 1, CodeTokenKind.OPERATOR); i++ }
        return i
    }

    private fun looksLikeTag(s: String, i: Int): Boolean = s.getOrNull(i + 1)?.let { it == '/' || it == '!' || it == '?' || it.isLetter() } ?: false
    private fun bracketAt(s: String, p0: Int): Pair<Int, String>? {
        if (s.getOrNull(p0) != '[') return null
        var p = p0 + 1; while (s.getOrNull(p) == '=') p++
        if (s.getOrNull(p) != '[') return null
        val eq = s.substring(p0 + 1, p); return (p + 1) to ("]" + eq + "]")
    }
    private fun scanGeneratorExpression(s: String, start: Int): Int {
        var depth = 0; var i = start
        while (i < s.length) {
            if (Thread.currentThread().isInterrupted) return s.length
            if (s.startsWith("$<", i)) { depth++; i += 2; continue }
            if (s[i] == '>') { depth--; i++; if (depth <= 0) return i } else i++
        }
        return s.length
    }
    private fun scanBrace(s: String, open: Int): Int {
        if (open < 0) return s.length
        var depth = 0; var i = open
        while (i < s.length) {
            if (Thread.currentThread().isInterrupted) return s.length
            when (s[i]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) return i + 1 } }
            i++
        }
        return s.length
    }
    private fun scanBlockComment(s: String, start: Int, nested: Boolean): Int {
        var depth = 1; var i = start + 2
        while (i < s.length - 1) {
            if (Thread.currentThread().isInterrupted) return s.length
            if (nested && s.startsWith("/*", i)) { depth++; i += 2 }
            else if (s.startsWith("*/", i)) { depth--; i += 2; if (depth == 0) return i }
            else i++
        }
        return s.length
    }
    private fun scanQuoted(s: String, start: Int, quote: Char): Int {
        var i = start + 1; var escaped = false
        while (i < s.length) {
            if (Thread.currentThread().isInterrupted) return s.length
            val ch = s[i]
            if (ch == quote && !escaped) return i + 1
            escaped = ch == '\\' && !escaped
            if (ch != '\\') escaped = false
            if (ch == '\n' && quote.code != 96) return i
            i++
        }
        return s.length
    }
    private fun scanString(s: String, start: Int, lang: String): Int {
        val quote = s[start]
        if ((quote == '"' || quote == '\'') && (s.startsWith("\"\"\"", start) || s.startsWith("'''", start))) {
            val d = if (quote == '"') "\"\"\"" else "'''"; val p = s.indexOf(d, start + 3)
            return if (p < 0) s.length else p + 3
        }
        return scanQuoted(s, start, quote)
    }
    private fun scanCppRawString(s: String, start: Int): Int {
        val open = s.indexOf('(', start + 2); if (open < 0 || open - start > 20) return start
        val d = s.substring(start + 2, open); if (d.any { it.isWhitespace() || it == ')' || it == '\\' }) return start
        val close = s.indexOf(")$d\"", open + 1); return if (close < 0) s.length else close + d.length + 2
    }
    private fun scanRustRawString(s: String, start: Int): Int {
        var p = start + 1; while (s.getOrNull(p) == '#') p++
        if (s.getOrNull(p) != '"') return start
        val hashes = s.substring(start + 1, p); val close = s.indexOf("\"$hashes", p + 1)
        return if (close < 0) s.length else close + hashes.length + 1
    }
    private fun scanNumber(s: String, start: Int): Int {
        var i = start
        if (s.startsWith("0x", i, true) || s.startsWith("0b", i, true) || s.startsWith("0o", i, true)) {
            i += 2; while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
        } else {
            while (i < s.length && (s[i].isDigit() || s[i] == '_')) i++
            if (s.getOrNull(i) == '.' && s.getOrNull(i + 1)?.isDigit() == true) { i++; while (i < s.length && (s[i].isDigit() || s[i] == '_')) i++ }
            if (s.getOrNull(i) == 'e' || s.getOrNull(i) == 'E') {
                val e = i++; if (s.getOrNull(i) == '+' || s.getOrNull(i) == '-') i++
                val d = i; while (i < s.length && s[i].isDigit()) i++; if (i == d) i = e
            }
            while (i < s.length && s[i] in "uUlLfFdDmM") i++
        }
        return maxOf(i, start + 1)
    }
    private fun isLineComment(s: String, i: Int, lang: String, extension: String): Boolean =
        (lang in slashComments && s.startsWith("//", i)) ||
        (lang == "css" && extension in setOf("scss", "sass", "less") && s.startsWith("//", i)) ||
        (lang in hashComments && s[i] == '#') ||
        (lang in dashComments && s.startsWith("--", i)) ||
        (lang in percentComments && s[i] == '%') ||
        (lang == "assembly" && s[i] == ';')
    private fun isLineStart(s: String, i: Int): Boolean {
        val p = if (i == 0) 0 else s.lastIndexOf('\n', i - 1) + 1
        return s.substring(p, i).isBlank()
    }
    private fun lineEnd(s: String, i: Int) = s.indexOf('\n', i).let { if (it < 0) s.length else it }
    private fun nextNonWhitespace(s: String, p0: Int): Int { var p = p0; while (p < s.length && s[p].isWhitespace()) p++; return p }
    private fun previousNonWhitespace(s: String, p0: Int): Char? { var p = p0; while (p >= 0 && s[p].isWhitespace()) p--; return s.getOrNull(p) }
    private fun isIdentStart(c: Char) = c == '_' || Character.isUnicodeIdentifierStart(c)
    private fun isIdentPart(c: Char) = c == '_' || Character.isUnicodeIdentifierPart(c)
    private val TWO_CHAR = setOf("==", "!=", "<=", ">=", "=>", "->", "::", "?.", "??", "&&", "||", "++", "--", "+=", "-=", "*=", "/=", "%=", "**", "<<", ">>", "..", "!!")
    private val THREE_CHAR = setOf("===", "!==", ">>>", "...", "??=")
    private fun add(out: MutableList<CodeToken>, start: Int, end: Int, kind: CodeTokenKind) { if (end > start) out += CodeToken(start, end, kind) }
}
