# lib/naming.sh — session naming. role names MUST NOT contain '_'; slug is
# unrestricted; names parse on the FIRST '_'. Source-once.
[[ -n "${_GORK_NAMING:-}" ]] && return 0; _GORK_NAMING=1

# Strip a redundant leading "<role>_" so polecat_polecat_* never forms.
normalize_slug(){ local role=$1 slug=$2; printf '%s' "${slug#${role}_}"; }
session_name(){ printf '%s_%s' "$1" "$2"; }            # role, slug -> role_slug
parse_session(){ local s=$1; printf '%s %s' "${s%%_*}" "${s#*_}"; }  # -> "role slug"
