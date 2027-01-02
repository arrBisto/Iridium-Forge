#ifndef IRIDIUM_FORGE_C_H
#define IRIDIUM_FORGE_C_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ForgeSsaInst {
    uint8_t opcode;
    uint8_t dst_sigil;
    uint8_t dst_reg;
    uint8_t flags;
    uint16_t arg0;
    uint16_t arg1;
    uint16_t arg2;
    uint16_t unit_tag;
    uint32_t imm;
} ForgeSsaInst;

typedef struct ForgeGateReport {
    uint32_t passed_mask;
    uint32_t failed_gate;
    uint32_t error_code;
    uint32_t inst_count;
} ForgeGateReport;

typedef struct ForgeBinaryProbe {
    uint32_t format_code;
    uint32_t arch_code;
    uint32_t bit_width;
    uint32_t section_count;
    uint64_t byte_length;
    uint64_t xxh3_low;
    uint64_t xxh3_high;
} ForgeBinaryProbe;

typedef void (*ForgeExtractProgressCb)(
    int64_t files_done,
    int64_t bytes_done,
    const char* current_entry,
    void* user_data);

int forge_runtime_init(const char* files_dir, const char* cache_dir);
void forge_runtime_shutdown(void);
int forge_ingest_fd(int fd, uint64_t byte_len, ForgeBinaryProbe* out_probe);
int forge_compile_iridium(const char* source_utf8, size_t source_len, ForgeGateReport* out_report);
uint32_t forge_adblock_match_host(const char* host_utf8, size_t host_len);
uint32_t forge_simhash_distance(const uint8_t* a32, const uint8_t* b32);
typedef void (*ForgePtyOutputCb)(const char* chunk_utf8, void* user_data);

int forge_proot_status(const char* rootfs_path);
int forge_pty_run_stream(const char* const* argv,
                         const char* const* envp,
                         const char* cwd,
                         int cols,
                         int rows,
                         int timeout_sec,
                         ForgePtyOutputCb out_cb,
                         void* user_data,
                         char* out_buf,
                         size_t out_cap,
                         int* out_exit_code);
int forge_voice_select(const char* voice_id);
void forge_llama_set_kernel_prompt(const char* kernel_prompt_utf8);
int forge_llama_load_model(const char* model_path, int n_ctx, int n_threads, int n_gpu_layers);
int forge_llama_load_draft_model(const char* draft_path);
void forge_llama_unload_draft_model(void);
void forge_llama_unload_model(void);
int forge_llama_is_loaded(void);
int forge_llama_has_gpu_backend(void);
const char* forge_llama_status(void);
typedef void (*ForgeTokenCb)(
    const char* piece_utf8,
    float tokens_per_sec,
    void* user_data);

int forge_llama_generate(const char* prompt_utf8,
                         const char* grammar_gbnf,
                         int max_tokens,
                         char* out_buf,
                         size_t out_cap);
int forge_llama_generate_stream(const char* prompt_utf8,
                                const char* grammar_gbnf,
                                int max_tokens,
                                int use_speculation,
                                ForgeTokenCb token_cb,
                                void* user_data,
                                char* out_buf,
                                size_t out_cap);
int forge_extract_tar_xz(const char* archive_path,
                         const char* dest_dir,
                         ForgeExtractProgressCb progress_cb,
                         void* user_data);
const char* forge_extract_last_error(void);

#ifdef __cplusplus
}
#endif

#endif
