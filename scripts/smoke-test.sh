#!/usr/bin/env bash
set -euo pipefail

BASE="${BASE:-http://localhost:9000}"
SLOT="${SLOT:-2026-12-20-10}"
BOOKING_ID="${BOOKING_ID:-booking-smoke-1}"

echo "BASE=$BASE"
echo "SLOT=$SLOT"

echo "1. Mark participants available"
curl -fsS -H "Content-Type: application/json" \
  -X POST \
  -d '{"participantId":"alice","participantType":"student"}' \
  "$BASE/flight/availability/$SLOT"

curl -fsS -H "Content-Type: application/json" \
  -X POST \
  -d '{"participantId":"superplane","participantType":"aircraft"}' \
  "$BASE/flight/availability/$SLOT"

curl -fsS -H "Content-Type: application/json" \
  -X POST \
  -d '{"participantId":"superteacher","participantType":"instructor"}' \
  "$BASE/flight/availability/$SLOT"

sleep 2

echo
echo "2. Query Alice available"
curl -fsS "$BASE/flight/slots/alice/available" | jq

echo
echo "3. Book slot"
curl -fsS -H "Content-Type: application/json" \
  -X POST \
  -d "{\"bookingId\":\"$BOOKING_ID\",\"studentId\":\"alice\",\"aircraftId\":\"superplane\",\"instructorId\":\"superteacher\"}" \
  "$BASE/flight/bookings/$SLOT"

sleep 2

echo
echo "4. Query Alice booked"
curl -fsS "$BASE/flight/slots/alice/booked" | jq

echo
echo "5. Cancel booking"
curl -fsS -X DELETE "$BASE/flight/bookings/$SLOT/$BOOKING_ID"

sleep 2

echo
echo "6. Final slot state"
curl -fsS "$BASE/flight/availability/$SLOT" | jq

echo
echo "7. Final Alice booked slots"
curl -fsS "$BASE/flight/slots/alice/booked" | jq

echo
echo "Smoke test completed"