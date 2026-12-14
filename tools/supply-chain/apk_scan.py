import zipfile,sys,re,collections
z=zipfile.ZipFile(sys.argv[1])
names=z.namelist()
print("entries",len(names))
c=collections.Counter()
for n in names:
    c[n.split('/')[0] if '/' in n else n]+=1
print(dict(c))
print([n for n in names if n.startswith(('lib/','assets/'))])
print([n for n in names if 'LICENSE' in n.upper() or 'NOTICE' in n.upper()])
pat=re.compile(rb'(com/google/firebase|com/google/android/gms|crashlytics|appsflyer|com/adjust|io/sentry|com/facebook|mixpanel|amplitude|com/flurry|com/applovin|com/unity3d|ads/|admob|segment/analytics|com/microsoft/appcenter|bugsnag|datadog|newrelic|onesignal|branch/referral|com/braze|posthog|telemetry)',re.I)
hits=collections.Counter()
for n in names:
    if n.endswith('.dex'):
        for m in pat.finditer(z.read(n)): hits[m.group(0).lower()]+=1
print("dex telemetry-pattern hits",dict(hits))
# top-level package prefixes in dex strings
pk=collections.Counter()
for n in names:
    if n.endswith('.dex'):
        for m in re.finditer(rb'L((?:[a-z][a-z0-9_]*/){1,2})[A-Za-z]',z.read(n)): pk[m.group(1).decode()]+=1
print(sorted(pk.items(), key=lambda x:-x[1])[:40])
