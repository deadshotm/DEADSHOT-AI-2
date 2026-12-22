#include <android/log.h>
#include <jni.h>
#include <iomanip>
#include <cmath>
#include <algorithm>
#include <vector>
#include <exception>
#include <string>
#include <fstream>
#include <cstdint>
#include <unistd.h>
#include <sampling.h>

#include "logging.h"
#include "chat.h"
#include "common.h"
#include "llama.h"

template<class T>
static std::string join(const std::vector<T> &values, const std::string &delim) {
    std::ostringstream str;
    for (size_t i = 0; i < values.size(); i++) {
        str << values[i];
        if (i < values.size() - 1) { str << delim; }
    }
    return str.str();
}

/**
 * LLama resources: context, model, batch and sampler
 */
constexpr int   N_THREADS_MIN           = 2;
constexpr int   N_THREADS_MAX           = 4;
constexpr int   N_THREADS_HEADROOM      = 2;

// Runtime context is selected from GGUF metadata, with safe allocation fallback.
static int g_context_size = 2048;
constexpr int   MIN_CONTEXT_SIZE        = 2048;
constexpr int   OVERFLOW_HEADROOM       = 4;
constexpr int   BATCH_SIZE              = 64;
constexpr float DEFAULT_SAMPLER_TEMP    = 0.3f;

static llama_model                      * g_model;
static llama_context                    * g_context;
static common_batch                       g_batch;
static common_chat_templates_ptr          g_chat_templates;
static common_sampler                   * g_sampler;

static uint64_t get_available_memory_bytes() {
    std::ifstream meminfo("/proc/meminfo");
    std::string label;
    std::string unit;
    uint64_t value = 0;
    while (meminfo >> label >> value >> unit) {
        if (label == "MemAvailable:") {
            return value * 1024ULL;
        }
    }
    return 0;
}

/**
 * Estimate KV-cache bytes/token from the model's own GQA metadata.
 * The estimate assumes FP16 K and V and adds a safety factor for graph,
 * allocator and backend overhead. MemAvailable is sampled after mmap model
 * loading so reclaimable GGUF pages are not mistaken for free context RAM.
 */
static int memory_safe_context_tokens(const llama_model * model, const int trained_context) {
    if (!model || trained_context <= 0) return 0;

    const int n_layers = llama_model_n_layer(model);
    const int n_heads = llama_model_n_head(model);
    const int n_heads_kv = llama_model_n_head_kv(model);
    const int n_embd = llama_model_n_embd(model);
    if (n_layers <= 0 || n_heads <= 0 || n_heads_kv <= 0 || n_embd <= 0 ||
        n_embd % n_heads != 0) {
        LOGw("%s: Incomplete model attention metadata; using a conservative 4096-token context.", __func__);
        return std::min(trained_context, 4096);
    }

    const uint64_t head_dim = (uint64_t) n_embd / (uint64_t) n_heads;
    // K + V, two bytes per element for each tensor.
    const uint64_t kv_bytes_per_token =
        (uint64_t) n_layers * (uint64_t) n_heads_kv * head_dim * 4ULL;
    if (kv_bytes_per_token == 0) return std::min(trained_context, 4096);

    const uint64_t available = get_available_memory_bytes();
    if (available == 0) {
        LOGw("%s: MemAvailable could not be read; using a conservative 4096-token context.", __func__);
        return std::min(trained_context, 4096);
    }

    constexpr uint64_t MIB = 1024ULL * 1024ULL;
    constexpr uint64_t OS_AND_RUNTIME_RESERVE = 640ULL * MIB;
    if (available <= OS_AND_RUNTIME_RESERVE) {
        LOGe("%s: Only %llu MiB available; insufficient headroom for a stable Qwen context.",
             __func__, (unsigned long long) (available / MIB));
        return 0;
    }

    // Use no more than 60% of memory above the reserve for KV cache.
    // The remaining memory is left for model working pages, Compose, audio and Android.
    const uint64_t kv_budget = ((available - OS_AND_RUNTIME_RESERVE) * 60ULL) / 100ULL;
    const uint64_t estimated_tokens = kv_budget / kv_bytes_per_token;
    const int aligned_tokens = (int) ((estimated_tokens / 1024ULL) * 1024ULL);
    const int safe_tokens = std::min(trained_context, aligned_tokens);
    LOGi("%s: available=%llu MiB, estimated KV=%llu bytes/token, safe context=%d, trained max=%d",
         __func__,
         (unsigned long long) (available / MIB),
         (unsigned long long) kv_bytes_per_token,
         safe_tokens,
         trained_context);
    return safe_tokens;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_init(JNIEnv *env, jobject /*unused*/, jstring nativeLibDir) {
    // Set llama log handler to Android
    llama_log_set(aichat_android_log_callback, nullptr);

    // CPU backend is statically linked into libai-chat.so for Android.
    // Do not depend on dynamically loaded ggml backend plugins being copied
    // into ApplicationInfo.nativeLibraryDir by the APK packager.
    (void) env;
    (void) nativeLibDir;
    llama_backend_init();

    bool cpu_backend_registered = false;
    const size_t backend_count = ggml_backend_reg_count();
    for (size_t index = 0; index < backend_count; ++index) {
        auto *backend = ggml_backend_reg_get(index);
        const char *backend_name = ggml_backend_reg_name(backend);
        LOGi("Registered GGML backend: %s", backend_name ? backend_name : "(unnamed)");
        if (backend_name && std::string(backend_name) == "CPU") {
            cpu_backend_registered = true;
        }
    }
    if (!cpu_backend_registered) {
        LOGe("llama.cpp initialized without a registered CPU backend");
        jclass exception_class = env->FindClass("java/lang/IllegalStateException");
        if (exception_class != nullptr) {
            env->ThrowNew(exception_class,
                "llama.cpp CPU backend is missing from this APK. The native runtime cannot load Qwen.");
        }
        return;
    }
    LOGi("GGML CPU backend initialized successfully (%zu registered backends).", backend_count);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_load(JNIEnv *env, jobject, jstring jmodel_path) {
    llama_model_params model_params = llama_model_default_params();
    // Keep model weights file-backed and reclaimable under Android memory pressure.
    // The pinned llama.cpp API replaced use_mmap/use_mlock with load_mode/lazy_mode.
    model_params.load_mode = LLAMA_LOAD_MODE_MMAP;
    model_params.lazy_mode = LLAMA_LAZY_MODE_AUTO;

    const auto *model_path = env->GetStringUTFChars(jmodel_path, 0);
    LOGd("%s: Loading model from: \n%s\n", __func__, model_path);

    auto *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jmodel_path, model_path);
    if (!model) {
        return 1;
    }
    g_model = model;
    return 0;
}

static llama_context *init_context(llama_model *model, const int n_ctx = g_context_size) {
    if (!model) {
        LOGe("%s: model cannot be null", __func__);
        return nullptr;
    }

    // Multi-threading setup
    const int n_threads = std::max(N_THREADS_MIN, std::min(N_THREADS_MAX,
                                                     (int) sysconf(_SC_NPROCESSORS_ONLN) -
                                                     N_THREADS_HEADROOM));
    LOGi("%s: Using %d threads", __func__, n_threads);

    // Context parameters setup
    llama_context_params ctx_params = llama_context_default_params();
    const int trained_context_size = llama_model_n_ctx_train(model);
    const int requested_context_size = n_ctx > 0 ? n_ctx : trained_context_size;
    ctx_params.n_ctx = std::min(requested_context_size, trained_context_size);
    LOGi("%s: Requested context=%d, trained maximum=%d, allocating=%d",
         __func__, requested_context_size, trained_context_size, (int) ctx_params.n_ctx);
    ctx_params.n_batch = BATCH_SIZE;
    ctx_params.n_ubatch = BATCH_SIZE;
    ctx_params.n_threads = n_threads;
    ctx_params.n_threads_batch = n_threads;
    auto *context = llama_init_from_model(g_model, ctx_params);
    if (context == nullptr) {
        LOGe("%s: llama_init_from_model() returned null)", __func__);
    }
    return context;
}

static common_sampler *new_sampler(float temp) {
    common_params_sampling sparams;
    sparams.temp = temp;
    return common_sampler_init(g_model, sparams);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_prepare(JNIEnv * /*env*/, jobject /*unused*/) {
    if (!g_model) {
        LOGe("%s: model must be loaded before prepare()", __func__);
        return 1;
    }

    const int trained_context_size = (int) llama_model_n_ctx_train(g_model);
    int selected_context_size = memory_safe_context_tokens(g_model, trained_context_size);
    if (selected_context_size < MIN_CONTEXT_SIZE) {
        LOGe("%s: Safe memory budget cannot support the minimum %d-token context. Close background apps and retry.",
             __func__, MIN_CONTEXT_SIZE);
        return 6;
    }
    llama_context *context = nullptr;
    while (selected_context_size >= MIN_CONTEXT_SIZE) {
        LOGi("%s: Trying trained Qwen context allocation: %d tokens", __func__, selected_context_size);
        context = init_context(g_model, selected_context_size);
        if (context) break;
        if (selected_context_size == MIN_CONTEXT_SIZE) break;
        selected_context_size = std::max(MIN_CONTEXT_SIZE, selected_context_size / 2);
    }
    if (!context) {
        LOGe("%s: Unable to allocate the minimum %d-token context", __func__, MIN_CONTEXT_SIZE);
        return 1;
    }
    g_context_size = selected_context_size;
    LOGi("%s: Active context=%d tokens; GGUF trained maximum=%d",
         __func__, g_context_size, trained_context_size);
    // Publish partial allocations immediately so the guarded unload path can
    // reclaim them if a later preparation stage fails.
    g_context = context;
    try {
        g_batch = common_batch(context);
        g_chat_templates = common_chat_templates_init(g_model, "");
        if (!g_chat_templates) {
            LOGe("%s: chat-template initialization returned null", __func__);
            return 2;
        }
        g_sampler = new_sampler(DEFAULT_SAMPLER_TEMP);
        if (!g_sampler) {
            LOGe("%s: sampler initialization returned null", __func__);
            return 3;
        }
    } catch (const std::exception & error) {
        LOGe("%s: native resource preparation failed: %s", __func__, error.what());
        return 4;
    } catch (...) {
        LOGe("%s: native resource preparation failed with an unknown exception", __func__);
        return 5;
    }
    return 0;
}

static std::string get_backend() {
    std::vector<std::string> backends;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        auto *reg = ggml_backend_reg_get(i);
        std::string name = ggml_backend_reg_name(reg);
        if (name != "CPU") {
            backends.push_back(ggml_backend_reg_name(reg));
        }
    }
    return backends.empty() ? "CPU" : join(backends, ",");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_systemInfo(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(llama_print_system_info());
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_benchModel(JNIEnv *env, jobject /*unused*/, jint pp, jint tg,
                                                      jint pl, jint nr) {
    auto *context = init_context(g_model, pp);
    if (!context) {
        const auto *const err_msg = "Fail to init_context! Bench aborted.";
        LOGe(err_msg);
        return env->NewStringUTF(err_msg);
    }

    auto pp_avg = 0.0;
    auto tg_avg = 0.0;
    auto pp_std = 0.0;
    auto tg_std = 0.0;

    const uint32_t n_ctx = llama_n_ctx(context);
    LOGi("n_ctx = %d", n_ctx);

    int i, j;
    int nri;
    for (nri = 0; nri < nr; nri++) {
        LOGi("Benchmark prompt processing (pp = %d)", pp);

        common_batch batch(context);

        const int n_tokens = pp;
        for (i = 0; i < n_tokens; i++) {
            batch.add(0, i, 0, false);
        }

        batch.set_output(batch.size() - 1, true);
        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp_start = ggml_time_us();
        if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGe("llama_decode() failed during prompt processing");
        }
        const auto t_pp_end = ggml_time_us();

        // bench text generation

        LOGi("Benchmark text generation (tg = %d)", tg);

        llama_memory_clear(llama_get_memory(context), false);
        const auto t_tg_start = ggml_time_us();
        for (i = 0; i < tg; i++) {
            batch.clear();
            for (j = 0; j < pl; j++) {
                batch.add(0, i, j, true);
            }

            if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                LOGe("llama_decode() failed during text generation");
            }
        }
        const auto t_tg_end = ggml_time_us();

        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp = double(t_pp_end - t_pp_start) / 1000000.0;
        const auto t_tg = double(t_tg_end - t_tg_start) / 1000000.0;

        const auto speed_pp = double(pp) / t_pp;
        const auto speed_tg = double(pl * tg) / t_tg;

        pp_avg += speed_pp;
        tg_avg += speed_tg;

        pp_std += speed_pp * speed_pp;
        tg_std += speed_tg * speed_tg;

        LOGi("pp %f t/s, tg %f t/s", speed_pp, speed_tg);
    }

    llama_free(context);

    pp_avg /= double(nr);
    tg_avg /= double(nr);

    if (nr > 1) {
        pp_std = sqrt(pp_std / double(nr - 1) - pp_avg * pp_avg * double(nr) / double(nr - 1));
        tg_std = sqrt(tg_std / double(nr - 1) - tg_avg * tg_avg * double(nr) / double(nr - 1));
    } else {
        pp_std = 0;
        tg_std = 0;
    }

    char model_desc[128];
    llama_model_desc(g_model, model_desc, sizeof(model_desc));

    const auto model_size = double(llama_model_size(g_model)) / 1024.0 / 1024.0 / 1024.0;
    const auto model_n_params = double(llama_model_n_params(g_model)) / 1e9;

    const auto backend = get_backend();
    std::stringstream result;
    result << std::setprecision(3);
    result << "| model | size | params | backend | test | t/s |\n";
    result << "| --- | --- | --- | --- | --- | --- |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | pp " << pp << " | " << pp_avg << " ± " << pp_std << " |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | tg " << tg << " | " << tg_avg << " ± " << tg_std << " |\n";
    return env->NewStringUTF(result.str().c_str());
}


/**
 * Completion loop's long-term states:
 * - chat management
 * - position tracking
 */
constexpr const char *ROLE_SYSTEM       = "system";
constexpr const char *ROLE_USER         = "user";
constexpr const char *ROLE_ASSISTANT    = "assistant";

static std::vector<common_chat_msg> chat_msgs;
static llama_pos system_prompt_position;
static llama_pos current_position;

static void reset_long_term_states(const bool clear_kv_cache = true) {
    chat_msgs.clear();
    system_prompt_position = 0;
    current_position = 0;

    // A failed model/context allocation can leave the engine in Error before
    // the KV cache exists. Cleanup must also be safe for that partial state.
    if (clear_kv_cache && g_context) {
        llama_memory_clear(llama_get_memory(g_context), false);
    }
}

/**
 * TODO-hyin: implement sliding-window version as a better alternative
 *
 * Context shifting by discarding the older half of the tokens appended after system prompt:
 * - take the [system_prompt_position] first tokens from the original prompt
 * - take half of the last (system_prompt_position - system_prompt_position) tokens
 * - recompute the logits in batches
 */
static void shift_context() {
    const int n_discard = (current_position - system_prompt_position) / 2;
    LOGi("%s: Discarding %d tokens", __func__, n_discard);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, system_prompt_position, system_prompt_position + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, system_prompt_position + n_discard, current_position, -n_discard);
    current_position -= n_discard;
    LOGi("%s: Context shifting done! Current position: %d", __func__, current_position);
}

static std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;
    // Respect the model's embedded Jinja chat template (required by newer instruction models).
    // Fall back to the legacy formatter if a third-party template cannot be evaluated.
    std::string formatted;
    try {
        formatted = common_chat_format_single(
                g_chat_templates.get(), chat_msgs, new_msg, role == ROLE_USER, /* use_jinja */ true);
    } catch (const std::exception & error) {
        LOGw("%s: Jinja chat formatting failed (%s); using legacy formatter.", __func__, error.what());
        formatted = common_chat_format_single(
                g_chat_templates.get(), chat_msgs, new_msg, role == ROLE_USER, /* use_jinja */ false);
    }
    chat_msgs.push_back(new_msg);
    LOGi("%s: Added %s message (%zu chars)", __func__, role.c_str(), content.size());
    return formatted;
}

/**
 * Completion loop's short-term states:
 * - stop generation position
 * - token chars caching
 * - current assistant message being generated
 */
static llama_pos stop_generation_position;
static std::string cached_token_chars;
static std::ostringstream assistant_ss;

static void reset_short_term_states() {
    stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
}

static int decode_tokens_in_batches(
        llama_context *context,
        common_batch &batch,
        const llama_tokens &tokens,
        const llama_pos start_pos,
        const bool compute_last_logit = false) {
    // Process tokens in batches using the global batch
    LOGd("%s: Decode %d tokens starting at position %d", __func__, (int) tokens.size(), start_pos);
    for (int i = 0; i < (int) tokens.size(); i += BATCH_SIZE) {
        const int cur_batch_size = std::min((int) tokens.size() - i, BATCH_SIZE);
        batch.clear();
        LOGv("%s: Preparing a batch size of %d starting at: %d", __func__, cur_batch_size, i);

        // Shift context if current batch cannot fit into the context
        if (start_pos + i + cur_batch_size >= g_context_size - OVERFLOW_HEADROOM) {
            LOGw("%s: Current batch won't fit into context! Shifting...", __func__);
            shift_context();
        }

        // Add tokens to the batch with proper positions
        for (int j = 0; j < cur_batch_size; j++) {
            const llama_token token_id = tokens[i + j];
            const llama_pos position = start_pos + i + j;
            const bool want_logit = compute_last_logit && (i + j == tokens.size() - 1);
            batch.add(token_id, position, 0, want_logit);
        }

        // Decode this batch
        const int decode_result = llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (decode_result) {
            LOGe("%s: llama_decode failed w/ %d", __func__, decode_result);
            return 1;
        }
    }
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_processSystemPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt
) {
    // Reset long-term & short-term states
    reset_long_term_states();
    reset_short_term_states();

    // Obtain system prompt from JEnv
    const auto *system_prompt = env->GetStringUTFChars(jsystem_prompt, nullptr);
    LOGd("%s: System prompt received (%zu chars)", __func__, strlen(system_prompt));
    std::string formatted_system_prompt(system_prompt);

    // Format system prompt if applicable
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_system_prompt = chat_add_and_format(ROLE_SYSTEM, system_prompt);
    }
    env->ReleaseStringUTFChars(jsystem_prompt, system_prompt);

    // Tokenize system prompt
    const auto system_tokens = common_tokenize(g_context, formatted_system_prompt,
                                               has_chat_template, has_chat_template);
    for (auto id: system_tokens) {
        LOGv("token: `%s`\t -> `%d`", common_token_to_piece(g_context, id).c_str(), id);
    }

    // Handle context overflow
    const int max_batch_size = g_context_size - OVERFLOW_HEADROOM;
    if ((int) system_tokens.size() > max_batch_size) {
        LOGe("%s: System prompt too long for context! %d tokens, max: %d",
             __func__, (int) system_tokens.size(), max_batch_size);
        return 1;
    }

    // Decode system tokens in batches
    if (decode_tokens_in_batches(g_context, g_batch, system_tokens, current_position)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    // Update position
    system_prompt_position = current_position = (int) system_tokens.size();
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_processUserPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring juser_prompt,
        jint n_predict
) {
    // Reset short-term states
    reset_short_term_states();

    // Obtain and tokenize user prompt
    const auto *const user_prompt = env->GetStringUTFChars(juser_prompt, nullptr);
    LOGd("%s: User prompt received (%zu chars)", __func__, strlen(user_prompt));
    std::string formatted_user_prompt(user_prompt);

    // Format user prompt if applicable
    const bool has_chat_template = common_chat_templates_was_explicit(g_chat_templates.get());
    if (has_chat_template) {
        formatted_user_prompt = chat_add_and_format(ROLE_USER, user_prompt);
    }
    env->ReleaseStringUTFChars(juser_prompt, user_prompt);

    // Decode formatted user prompts
    auto user_tokens = common_tokenize(g_context, formatted_user_prompt, has_chat_template, has_chat_template);
    // Reserve room for the system prompt, this user message, and the requested
    // response. Reject oversized input rather than silently truncating private context.
    const int user_prompt_size = (int) user_tokens.size();
    const int remaining_context = g_context_size - OVERFLOW_HEADROOM - current_position - n_predict;
    if (remaining_context <= 0 || user_prompt_size > remaining_context) {
        LOGe("%s: Prompt exceeds available context (input=%d, remaining=%d, output=%d)",
             __func__, user_prompt_size, remaining_context, n_predict);
        return 3;
    }

    // Decode user tokens in batches
    if (decode_tokens_in_batches(g_context, g_batch, user_tokens, current_position, true)) {
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    // Update position using exactly the tokens decoded above.
    current_position += (int) user_tokens.size();
    stop_generation_position = current_position + n_predict;
    return 0;
}

static bool is_valid_utf8(const char *string) {
    if (!string) { return true; }

    const auto *bytes = (const unsigned char *) string;
    int num;

    while (*bytes != 0x00) {
        if ((*bytes & 0x80) == 0x00) {
            // U+0000 to U+007F
            num = 1;
        } else if ((*bytes & 0xE0) == 0xC0) {
            // U+0080 to U+07FF
            num = 2;
        } else if ((*bytes & 0xF0) == 0xE0) {
            // U+0800 to U+FFFF
            num = 3;
        } else if ((*bytes & 0xF8) == 0xF0) {
            // U+10000 to U+10FFFF
            num = 4;
        } else {
            return false;
        }

        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) {
                return false;
            }
            bytes += 1;
        }
    }
    return true;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_generateNextToken(
        JNIEnv *env,
        jobject /*unused*/
) {
    // Infinite text generation via context shifting
    if (current_position >= g_context_size - OVERFLOW_HEADROOM) {
        LOGw("%s: Context full! Shifting...", __func__);
        shift_context();
    }

    // Stop if reaching the marked position
    if (current_position >= stop_generation_position) {
        LOGw("%s: STOP: hitting stop position: %d", __func__, stop_generation_position);
        return nullptr;
    }

    // Sample next token
    const auto new_token_id = common_sampler_sample(g_sampler, g_context, -1);
    common_sampler_accept(g_sampler, new_token_id, true);

    // Populate the batch with new token, then decode
    g_batch.clear();
    g_batch.add(new_token_id, current_position, 0, true);
    if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
        LOGe("%s: llama_decode() failed for generated token", __func__);
        return nullptr;
    }

    // Update position
    current_position++;

    // Stop if next token is EOG
    if (llama_vocab_is_eog(llama_model_get_vocab(g_model), new_token_id)) {
        LOGd("id: %d,\tIS EOG!\nSTOP.", new_token_id);
        chat_add_and_format(ROLE_ASSISTANT, assistant_ss.str());
        return nullptr;
    }

    // If not EOG, convert to text
    auto new_token_chars = common_token_to_piece(g_context, new_token_id);
    cached_token_chars += new_token_chars;

    // Create and return a valid UTF-8 Java string
    jstring result = nullptr;
    if (is_valid_utf8(cached_token_chars.c_str())) {
        result = env->NewStringUTF(cached_token_chars.c_str());
        LOGv("id: %d,\tcached: `%s`,\tnew: `%s`", new_token_id, cached_token_chars.c_str(), new_token_chars.c_str());

        assistant_ss << cached_token_chars;
        cached_token_chars.clear();
    } else {
        LOGv("id: %d,\tappend to cache", new_token_id);
        result = env->NewStringUTF("");
    }
    return result;
}


extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_unload(JNIEnv * /*unused*/, jobject /*unused*/) {
    // Reset long-term & short-term states. Each pointer is checked because
    // model loading and context preparation can fail part-way through.
    reset_long_term_states();
    reset_short_term_states();

    if (g_sampler) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_context_size = MIN_CONTEXT_SIZE;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_shutdown(JNIEnv *, jobject /*unused*/) {
    llama_backend_free();
}
