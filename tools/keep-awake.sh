#!/bin/bash
# نبضة إبقاء خادم بحث سكريبد (university-portal على Render المجاني)
# مستيقظا في ساعات الدراسة فقط: 07:00-22:59 بتوقيت الجزائر.
# ينام بعد 15 دقيقة بلا طلب، فالنبضة كل 10 دقائق تكفي.
# حدود Render المجانية: 750 ساعة/شهر لكل مساحة العمل، تتقاسمها
# 7 خدمات مجانية عند محمد. نافذة 16 ساعة/يوم = ~496 ساعة/شهر لهذه
# الخدمة وحدها، ويبقى ~254 للباقي. إيقاظها 24/7 = 744 ساعة ويوقف
# كل الخدمات المجانية عند نفاد الحصة، فلا يفعل أبدا.
# الإيقاف: KEEP_AWAKE=0 أو تعطيل workflow keep-awake في GitHub Actions.
set -u
[ "${KEEP_AWAKE:-1}" = "0" ] && { echo "keep-awake: disabled"; exit 0; }
hour=$(TZ=Africa/Algiers date +%H)
if [ "$hour" -lt 7 ] || [ "$hour" -gt 22 ]; then
  echo "keep-awake: outside window (Algiers $hour), skip"; exit 0
fi
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 90 \
  https://university-portal-gv78.onrender.com/api/health || echo 000)
echo "keep-awake: health=$code at $(TZ=Africa/Algiers date '+%F %T')"
[ "$code" = "200" ]
