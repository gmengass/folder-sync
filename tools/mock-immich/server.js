// Stand-in for the parts of Immich v2.7.5 that the app uses. Like Immich, it parses uploads with
// multer, checks the file name while the file arrives, and recognises duplicates by SHA-1.
const express = require('express');
const multer = require('multer');
const { createHash, randomUUID } = require('node:crypto');

const KEYS = { 'good-key': ['asset.upload'], 'read-only-key': ['asset.read'] };
const assets = new Map(); // sha1 -> asset

const app = express();
app.get('/api/server/version', (_, res) => res.json({ major: 2, minor: 7, patch: 5 }));
app.get('/_assets', (_, res) => res.json([...assets.values()])); // for the tests

app.post('/_delete/:filename', (req, res) => {
  // for the tests: gone for good, not in the trash
  for (const [sha1, a] of assets) if (a.filename === req.params.filename) assets.delete(sha1);
  res.sendStatus(204);
});

app.use('/api', (req, res, next) => {
  req.permissions = KEYS[req.headers['x-api-key']];
  if (!req.permissions) return res.status(401).json({ message: 'Invalid API key', statusCode: 401 });
  next();
});
const needs = (permission) => (req, res, next) =>
  req.permissions.includes(permission)
    ? next()
    : res.status(403).json({ message: `Missing required permission: ${permission}`, statusCode: 403 });

app.get('/api/api-keys/me', (req, res) => res.json({ id: randomUUID(), permissions: req.permissions }));

app.post('/api/assets/bulk-upload-check', needs('asset.upload'), express.json({ limit: '10mb' }), (req, res) =>
  res.json({
    results: req.body.assets.map(({ id, checksum }) =>
      assets.has(checksum)
        ? { id, action: 'reject', reason: 'duplicate', assetId: assets.get(checksum).id, isTrashed: false }
        : { id, action: 'accept' },
    ),
  }),
);

const upload = multer({
  storage: multer.memoryStorage(),
  fileFilter: (req, file, done) => {
    const name = req.body.filename || file.originalname;
    if (/\.(jpe?g|png|mp4)$/i.test(name)) return done(null, true);
    done(Object.assign(new Error(`Unsupported file type ${name}`), { status: 400 }));
  },
}).single('assetData');

app.post('/api/assets', needs('asset.upload'), upload, (req, res) => {
  const missing = ['deviceAssetId', 'deviceId', 'fileCreatedAt', 'fileModifiedAt'].filter((f) => !req.body[f]);
  if (missing.length || !req.file?.size || isNaN(Date.parse(req.body.fileCreatedAt))) {
    return res.status(400).json({ message: [`invalid: ${missing}`], statusCode: 400 });
  }
  const sha1 = createHash('sha1').update(req.file.buffer).digest('hex');
  const existing = assets.get(sha1);
  if (existing) return res.status(200).json({ id: existing.id, status: 'duplicate' });
  const asset = { id: randomUUID(), sha1, filename: req.body.filename, createdAt: req.body.fileCreatedAt };
  assets.set(sha1, asset);
  res.status(201).json({ id: asset.id, status: 'created' });
});

app.use((err, _req, res, _next) =>
  res.status(err.status || 500).json({ message: err.message, statusCode: err.status || 500 }));

const port = process.env.PORT || 2283;
app.listen(port, '0.0.0.0', () => console.log(`mock Immich on ${port}`));
