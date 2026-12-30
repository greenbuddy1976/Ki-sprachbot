// Runs one GGUF model with llama.cpp. All calls except abbrechen() come from one thread.
#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "sampling.h"

namespace {

constexpr int STAPEL = 512;

llama_model * g_modell = nullptr;
llama_context * g_kontext = nullptr;
common_chat_templates_ptr g_vorlage;
llama_tokens g_drin;  // the tokens the context holds right now
std::atomic<bool> g_halt{false};

void melde(ggml_log_level stufe, const char * text, void *) {
    if (stufe == GGML_LOG_LEVEL_ERROR || stufe == GGML_LOG_LEVEL_WARN) {
        __android_log_write(ANDROID_LOG_WARN, "llama", text);
    }
}

// Texts cross as bytes: JNI's own strings cannot hold emojis and would end the process.
std::string lies(JNIEnv * env, jbyteArray a) {
    std::string s(env->GetArrayLength(a), '\0');
    env->GetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<jbyte *>(s.data()));
    return s;
}

jbyteArray gib(JNIEnv * env, const std::string & s) {
    jbyteArray a = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

// Length of the start of s that ends on a complete UTF-8 character.
size_t ganze_zeichen(const std::string & s) {
    size_t i = s.size(), zurueck = 0;
    while (i > 0 && zurueck < 4) {
        --i;
        ++zurueck;
        const unsigned char c = s[i];
        if ((c & 0xC0) == 0x80) continue;
        const size_t soll = c < 0x80 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : 4;
        return zurueck >= soll ? s.size() : i;
    }
    return s.size();
}

void entlade() {
    g_vorlage.reset();
    g_drin.clear();
    if (g_kontext) llama_free(g_kontext);
    if (g_modell) llama_model_free(g_modell);
    g_kontext = nullptr;
    g_modell = nullptr;
}

void vergiss() {
    llama_memory_clear(llama_get_memory(g_kontext), true);
    g_drin.clear();
}

struct Eingabe {
    llama_tokens tokens;
    std::vector<std::string> stopps;
};

Eingabe baue(JNIEnv * env, jobjectArray rollen, jobjectArray texte, bool antwort_folgt) {
    common_chat_templates_inputs in;
    for (jsize i = 0; i < env->GetArrayLength(rollen); i++) {
        auto r = (jbyteArray) env->GetObjectArrayElement(rollen, i);
        auto t = (jbyteArray) env->GetObjectArrayElement(texte, i);
        common_chat_msg m;
        m.role = lies(env, r);
        m.content = lies(env, t);
        in.messages.push_back(m);
        env->DeleteLocalRef(r);
        env->DeleteLocalRef(t);
    }
    in.add_generation_prompt = antwort_folgt;
    in.enable_thinking = false;  // thinking aloud would only delay the spoken answer
    auto p = common_chat_templates_apply(g_vorlage.get(), in);
    return {common_tokenize(g_kontext, p.prompt.str(), true, true), p.additional_stops};
}

// Makes the context hold exactly these tokens and reads only what is new.
const char * lies_ein(const llama_tokens & soll) {
    const size_t platz = llama_n_ctx(g_kontext);
    if (soll.empty()) return "leere Eingabe";
    if (soll.size() + 8 >= platz) return "zu lang";
    size_t gleich = 0;
    while (gleich < g_drin.size() && gleich < soll.size() && g_drin[gleich] == soll[gleich]) gleich++;
    if (gleich == soll.size()) gleich--;  // the last token must be read to get an answer
    if (gleich < g_drin.size()) {
        // Some models cannot forget only the end; then everything is read again.
        if (llama_memory_seq_rm(llama_get_memory(g_kontext), 0, (llama_pos) gleich, -1)) {
            g_drin.resize(gleich);
        } else {
            vergiss();
            gleich = 0;
        }
    }
    common_batch b(g_kontext);
    for (size_t i = gleich; i < soll.size(); i += STAPEL) {
        const size_t ende = std::min(soll.size(), i + STAPEL);
        b.clear();
        for (size_t j = i; j < ende; j++) b.add(soll[j], (llama_pos) j, 0, j + 1 == soll.size());
        if (llama_process(g_kontext, LLAMA_PROCESS_TYPE_DECODE, b.get()) != 0) {
            vergiss();
            return g_halt ? "abgebrochen" : "Lesen fehlgeschlagen";
        }
        g_drin.insert(g_drin.end(), soll.begin() + i, soll.begin() + ende);
    }
    return nullptr;
}

}  // namespace

#define NATIV(typ, name) extern "C" JNIEXPORT typ JNICALL Java_de_plauderki_ki_Llama_##name

NATIV(void, start)(JNIEnv * env, jobject, jbyteArray ordner) {
    llama_log_set(melde, nullptr);
    ggml_backend_load_all_from_path(lies(env, ordner).c_str());
    llama_backend_init();
}

// Returns an error, or an empty text when the model is ready.
NATIV(jbyteArray, laden)(JNIEnv * env, jobject, jbyteArray pfad, jint groesse, jint faeden) {
    entlade();
    g_halt = false;
    try {
        auto mp = llama_model_default_params();
        g_modell = llama_model_load_from_file(lies(env, pfad).c_str(), mp);
        if (!g_modell) return gib(env, "Diese Modelldatei kann nicht geladen werden.");
        auto cp = llama_context_default_params();
        const int gelernt = llama_model_n_ctx_train(g_modell);
        cp.n_ctx = gelernt > 0 ? std::min((int) groesse, gelernt) : groesse;
        cp.n_batch = STAPEL;
        cp.n_ubatch = STAPEL;
        cp.n_threads = faeden;
        cp.n_threads_batch = faeden;
        cp.swa_full = true;  // needed to take back the end of the conversation
        cp.abort_callback = [](void *) { return g_halt.load(); };
        g_kontext = llama_init_from_model(g_modell, cp);
        if (!g_kontext) {
            entlade();
            return gib(env, "Zu wenig Speicher für dieses Modell.");
        }
        g_vorlage = common_chat_templates_init(g_modell, "");
        return gib(env, "");
    } catch (const std::exception & e) {
        entlade();
        return gib(env, std::string("Fehler beim Laden: ") + e.what());
    }
}

// Reads the conversation so far, so that the next answer starts quickly.
NATIV(jbyteArray, vorlesen)(JNIEnv * env, jobject, jobjectArray rollen, jobjectArray texte) {
    if (!g_kontext) return gib(env, "Kein Modell geladen");
    g_halt = false;
    try {
        const char * f = lies_ein(baue(env, rollen, texte, false).tokens);
        return gib(env, f ? f : "");
    } catch (const std::exception & e) {
        return gib(env, e.what());
    }
}

NATIV(jbyteArray, antworte)(JNIEnv * env, jobject, jobjectArray rollen, jobjectArray texte, jint hoechstens, jfloat hitze, jobject ruf) {
    if (!g_kontext) return gib(env, "Kein Modell geladen");
    g_halt = false;
    jmethodID stueck = env->GetMethodID(env->GetObjectClass(ruf), "stueck", "([B)V");
    try {
        const Eingabe e = baue(env, rollen, texte, true);
        if (const char * f = lies_ein(e.tokens)) return gib(env, f);

        common_params_sampling sp;
        sp.temp = hitze;
        sp.top_k = 40;
        sp.top_p = 0.95f;
        sp.min_p = 0.05f;
        sp.penalty_repeat = 1.05f;
        common_sampler_ptr wahl(common_sampler_init(g_modell, sp));
        if (!wahl) return gib(env, "Auswahl fehlgeschlagen");

        const llama_vocab * vokabeln = llama_model_get_vocab(g_modell);
        common_batch b(g_kontext);
        std::string rest, alles;
        for (int n = 0; n < hoechstens && !g_halt && g_drin.size() + 4 < llama_n_ctx(g_kontext); n++) {
            const llama_token t = common_sampler_sample(wahl.get(), g_kontext, -1);
            common_sampler_accept(wahl.get(), t, true);
            if (llama_vocab_is_eog(vokabeln, t)) break;
            const std::string neu = common_token_to_piece(g_kontext, t, false);
            rest += neu;
            alles += neu;
            bool schluss = false;
            for (const auto & s : e.stopps) schluss |= !s.empty() && alles.find(s) != std::string::npos;
            if (schluss) break;
            if (const size_t k = ganze_zeichen(rest)) {
                jbyteArray a = gib(env, rest.substr(0, k));
                rest.erase(0, k);
                env->CallVoidMethod(ruf, stueck, a);
                env->DeleteLocalRef(a);
                if (env->ExceptionCheck()) return nullptr;
            }
            b.clear();
            b.add(t, (llama_pos) g_drin.size(), 0, true);
            if (llama_process(g_kontext, LLAMA_PROCESS_TYPE_DECODE, b.get()) != 0) {
                vergiss();
                return gib(env, g_halt ? "" : "Rechnen fehlgeschlagen");
            }
            g_drin.push_back(t);
        }
        return gib(env, "");
    } catch (const std::exception & e) {
        return gib(env, e.what());
    }
}

NATIV(void, abbrechen)(JNIEnv *, jobject) { g_halt = true; }

// Keeps what the model has read, so that a long conversation continues at once after a restart.
NATIV(jboolean, sichern)(JNIEnv * env, jobject, jbyteArray pfad) {
    if (!g_kontext || g_drin.empty()) return false;
    return llama_state_seq_save_file(g_kontext, lies(env, pfad).c_str(), 0, g_drin.data(), g_drin.size()) > 0;
}

NATIV(jint, wiederholen)(JNIEnv * env, jobject, jbyteArray pfad) {
    if (!g_kontext) return 0;
    llama_tokens t(llama_n_ctx(g_kontext));
    size_t n = 0;
    if (llama_state_seq_load_file(g_kontext, lies(env, pfad).c_str(), 0, t.data(), t.size(), &n) == 0) {
        vergiss();
        return 0;
    }
    t.resize(n);
    g_drin = t;
    return (jint) n;
}

NATIV(jbyteArray, info)(JNIEnv * env, jobject) {
    char name[128] = "";
    if (g_modell) llama_model_desc(g_modell, name, sizeof name);
    return gib(env, std::string(name) + " | " + llama_print_system_info());
}
