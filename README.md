# Z chat: সেটআপ

## ১. Firebase
1. console.firebase.google.com-এ প্রজেক্ট খুলুন।
2. Android অ্যাপ যোগ করুন। প্যাকেজ নাম: `com.android.zchat`। SHA-1: `keystore-info.txt` ফাইলে আছে।
3. Authentication → Sign-in method → Google চালু করুন।
4. Firestore Database তৈরি করুন, তারপর Rules ট্যাবে `firestore.rules`-এর লেখা বসিয়ে Publish করুন।
5. ধাপ ৩-এর **পরে** `google-services.json` ডাউনলোড করুন।

## ২. Telegram
বটকে চ্যানেলের Admin করুন (মেসেজ পোস্ট করার অনুমতি সহ)।

## ৩. GitHub
Repo → Settings → Secrets and variables → Actions → New repository secret:

| নাম | মান |
|---|---|
| `GOOGLE_SERVICES_JSON` | ফাইলের পুরো লেখা |
| `KEYSTORE_BASE64` | `keystore-info.txt`-এর base64 লেখা |
| `TELEGRAM_BOT_TOKEN` | বট টোকেন |
| `TELEGRAM_CHAT_ID` | চ্যানেল আইডি |

তারপর Actions → Build APK → Run workflow। শেষ হলে `zchat-apk` ডাউনলোড করুন।

## সতর্কতা
- টোকেন APK-র ভেতরে থাকে। যে কেউ APK খুলে তা বের করতে পারে। শুধু নিজের পরীক্ষার জন্য ব্যবহার করুন, অন্যদের দেওয়ার আগে মাঝখানে সার্ভার বসান।
- `keystore-info.txt` রিপোতে আপলোড করবেন না।

## এই ভার্সনে নেই
অ্যাপ বন্ধ থাকলে নোটিফিকেশন, কল, গ্রুপ, স্ট্যাটাস, ভয়েস মেসেজ, ১৯ MB-র বড় ফাইল।
