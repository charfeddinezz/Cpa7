#!/bin/bash
# ===================================================
#  OpenCode Web - Codespaces Launcher (v4)
#  مميزات: فتح الرابط تلقائيًا + إبقاء الجلسة نشطة
# ===================================================
set -euo pipefail

# ---------- إعدادات ----------
OPENCODE_PORT="${OPENCODE_PORT:-3000}"
LOG_FILE="/tmp/opencode-web.log"
PID_FILE="/tmp/opencode-web.pid"
KEEPALIVE_PID_FILE="/tmp/opencode-keepalive.pid"
STARTUP_TIMEOUT=30
KEEPALIVE_INTERVAL=600   # كل 10 دقائق (ثانية)

# ---------- دوال مساعدة ----------
log_info()  { echo -e "\033[1;36m$*\033[0m"; }
log_ok()    { echo -e "\033[1;32m✓ $*\033[0m"; }
log_warn()  { echo -e "\033[1;33m⚠ $*\033[0m"; }
log_err()   { echo -e "\033[1;31m✗ $*\033[0m"; }

cleanup() {
    local exit_code=$?
    if [ "${1:-}" = "force" ]; then
        # إيقاف OpenCode
        if [ -f "$PID_FILE" ]; then
            local pid; pid=$(cat "$PID_FILE")
            if kill -0 "$pid" 2>/dev/null; then
                log_warn "إيقاف خادم OpenCode (PID: $pid)..."
                kill -TERM "$pid" 2>/dev/null || true
                sleep 2
                kill -KILL "$pid" 2>/dev/null || true
            fi
            rm -f "$PID_FILE"
        fi
        # إيقاف keep-alive
        if [ -f "$KEEPALIVE_PID_FILE" ]; then
            local kpid; kpid=$(cat "$KEEPALIVE_PID_FILE")
            kill "$kpid" 2>/dev/null || true
            rm -f "$KEEPALIVE_PID_FILE"
        fi
    fi
    exit "$exit_code"
}
trap 'cleanup' EXIT
trap 'cleanup force; exit 0' INT TERM

# ---------- [0/6] المتطلبات ----------
log_info "[0/6] التحقق من المتطلبات..."
for cmd in npm curl git; do
    command -v "$cmd" &>/dev/null || { log_err "الأمر '$cmd' غير متوفر."; exit 1; }
done
log_ok "المتطلبات متوفرة."

# ---------- [1/6] مستودع Git ----------
log_info "[1/6] التحقق من مستودع Git..."
if git rev-parse --is-inside-work-tree &>/dev/null; then
    log_ok "المستودع: $(git remote get-url origin 2>/dev/null || echo 'بدون remote')"
else
    log_warn "لست داخل مستودع Git."
fi

# ---------- [2/6] منع التشغيل المزدوج ----------
log_info "[2/6] التحقق من تشغيل سابق..."
SKIP_START=0
if [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE" 2>/dev/null)" 2>/dev/null; then
    log_warn "OpenCode يعمل بالفعل (PID: $(cat "$PID_FILE"))."
    SKIP_START=1
else
    rm -f "$PID_FILE"
fi

# ---------- [3/6] تثبيت OpenCode (بدون مصادقة) ----------
if [ "$SKIP_START" -eq 0 ]; then
    log_info "[3/6] تثبيت OpenCode (وضع مفتوح)..."
    command -v opencode &>/dev/null || npm install -g opencode-ai@latest
    log_ok "OpenCode جاهز: $(opencode --version 2>/dev/null || echo 'installed')"
    unset OPENCODE_SERVER_PASSWORD
    unset OPENCODE_SERVER_USERNAME
    log_warn "🔓 المصادقة معطّلة."
fi

# ---------- [4/6] تشغيل الخادم + فحص الصحة ----------
if [ "$SKIP_START" -eq 0 ]; then
    log_info "[4/6] تشغيل OpenCode Web..."
    setsid nohup opencode web --hostname 0.0.0.0 --port "$OPENCODE_PORT" \
        > "$LOG_FILE" 2>&1 &
    OPENCODE_PID=$!
    echo "$OPENCODE_PID" > "$PID_FILE"

    log_info "انتظار الجاهزية (حتى ${STARTUP_TIMEOUT}s)..."
    READY=0
    for _ in $(seq 1 "$STARTUP_TIMEOUT"); do
        if curl -sf "http://127.0.0.1:${OPENCODE_PORT}/global/health" >/dev/null 2>&1; then
            READY=1; break
        fi
        if ! kill -0 "$OPENCODE_PID" 2>/dev/null; then
            log_err "توقف الخادم. آخر السجل:"; tail -n 20 "$LOG_FILE"; exit 1
        fi
        sleep 1
    done
    [ "$READY" -eq 1 ] || { log_err "انتهت المهلة."; tail -n 20 "$LOG_FILE"; exit 1; }
    log_ok "الخادم جاهز (PID: $OPENCODE_PID)."
else
    log_ok "الخادم يعمل مسبقًا (PID: $(cat "$PID_FILE"))."
fi

# ---------- [4.5/6] ضبط رؤية المنفذ + استخراج الرابط ----------
ACCESS_URL=""
if command -v gh &>/dev/null && [ -n "${CODESPACE_NAME:-}" ]; then
    log_info "ضبط رؤية المنفذ ${OPENCODE_PORT} كـ public..."
    gh codespace ports visibility "${OPENCODE_PORT}:public" -c "$CODESPACE_NAME" &>/dev/null \
        && log_ok "تم ضبط الرؤية." \
        || log_warn "تعذّر ضبط الرؤية تلقائيًا."

    # استخراج رابط التصفح الرسمي من gh
    ACCESS_URL=$(gh codespace ports -c "$CODESPACE_NAME" \
        --json sourcePort,browseUrl 2>/dev/null \
        | grep -o "\"browseUrl\":\"[^\"]*\"" | head -1 \
        | sed 's/"browseUrl":"//;s/"//' || true)
fi

# إذا لم نستخرج الرابط، نبنيه يدويًا
if [ -z "$ACCESS_URL" ] && [ -n "${CODESPACE_NAME:-}" ] && [ -n "${GITHUB_CODESPACES_PORT_FORWARDING_DOMAIN:-}" ]; then
    ACCESS_URL="https://${CODESPACE_NAME}-${OPENCODE_PORT}.${GITHUB_CODESPACES_PORT_FORWARDING_DOMAIN}"
fi

# ---------- [5/6] فتح الرابط تلقائيًا في المتصفح ----------
if [ -n "$ACCESS_URL" ]; then
    log_info "[5/6] فتح الرابط تلقائيًا..."
    OPENED=0

    # الطريقة 1: code --openExternal (يعمل داخل جلسة VS Code)
    if command -v code &>/dev/null; then
        if code --openExternal "$ACCESS_URL" &>/dev/null; then
            log_ok "تم فتح الرابط عبر VS Code."
            OPENED=1
        fi
    fi

    # الطريقة 2: xdg-open مع BROWSER المخصص (احتياطي)
    if [ "$OPENED" -eq 0 ] && command -v xdg-open &>/dev/null; then
        if BROWSER='code --openExternal' xdg-open "$ACCESS_URL" &>/dev/null; then
            log_ok "تم فتح الرابط عبر xdg-open."
            OPENED=1
        fi
    fi

    if [ "$OPENED" -eq 0 ]; then
        log_warn "تعذّر الفتح التلقائي. افتح الرابط يدويًا: $ACCESS_URL"
    fi
else
    log_warn "لم نتمكن من تحديد الرابط. افتح تبويب Ports يدويًا."
fi

# ---------- [5.5/6] تفعيل keep-alive (اختياري) ----------
# يبقي الجلسة نشطة عبر إخراج دوري في الطرفية (يعيد ضبط مؤقت الخمول).
# ⚠️ تحذير: قد يُعتبر نشاطًا وهميًا؛ استخدمه على مسؤوليتك.
if [ "${OPENCODE_KEEPALIVE:-0}" = "1" ]; then
    log_info "تفعيل keep-alive كل ${KEEPALIVE_INTERVAL}s..."
    (
        while true; do
            sleep "$KEEPALIVE_INTERVAL"
            echo "[$(date '+%H:%M:%S')] keep-alive ping" > /dev/tty 2>/dev/null || true
        done
    ) &
    echo $! > "$KEEPALIVE_PID_FILE"
    log_ok "keep-alive يعمل (PID: $(cat "$KEEPALIVE_PID_FILE"))."
else
    log_warn "keep-alive غير مفعّل (شغّله بـ OPENCODE_KEEPALIVE=1)."
fi

# ---------- [6/6] عرض المعلومات ----------
log_info "[6/6] معلومات الوصول:"
echo -e "\033[1;33m====================================================\033[0m"
[ -n "$ACCESS_URL" ] && echo -e "\033[1;35m🌐  $ACCESS_URL\033[0m" || log_warn "افتح تبويب Ports."
echo -e "\033[1;33m----------------------------------------------------\033[0m"
echo -e "\033[1;32m🔓 الوصول مفتوح: لا كلمة مرور\033[0m"
echo -e "\033[1;33m----------------------------------------------------\033[0m"
echo -e "\033[1;37m⏱️  مهلة الخمول القصوى في Codespaces: 240 دقيقة (4 ساعات)\033[0m"
echo -e "\033[1;37m⏱️  أقصى عمر للـ Codespace: 12 ساعة (حد GitHub)\033[0m"
echo -e "\033[1;33m----------------------------------------------------\033[0m"
echo -e "\033[1;33mℹ️  لإيقاف كل شيء: kill \$(cat $PID_FILE) \$(cat $KEEPALIVE_PID_FILE) 2>/dev/null\033[0m"
echo -e "\033[1;33mℹ️  لمتابعة السجل: tail -f $LOG_FILE\033[0m"
echo -e "\033[1;33m====================================================\033[0m\n"
