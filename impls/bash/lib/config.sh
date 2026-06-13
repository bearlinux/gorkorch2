# lib/config.sh — yq-backed YAML config. Source-once.
[[ -n "${_GORK_CONFIG_LIB:-}" ]] && return 0; _GORK_CONFIG_LIB=1

config_file(){ printf '%s' "${GORK_CONFIG:-$HOME/.config/gork/city.yaml}"; }

# Scalar by yq path expr, e.g. config_get '.city' ; missing -> empty string.
config_get(){ require_cmd yq; yq "$1 // \"\"" "$(config_file)" 2>/dev/null; }

# Array elements (one per line), e.g. config_list '.layers'.
config_list(){ require_cmd yq; yq "$1[]" "$(config_file)" 2>/dev/null; }

# cli arg wins, else config path, else default.
resolve(){
  local cli=$1 path=$2 def=${3:-}
  if [[ -n "$cli" ]]; then printf '%s' "$cli"; return; fi
  local v; v=$(config_get "$path"); printf '%s' "${v:-$def}"
}

expand_tilde(){ local p=$1; [[ "$p" == "~"* ]] && p="${HOME}${p#\~}"; printf '%s' "$p"; }
