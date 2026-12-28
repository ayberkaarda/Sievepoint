export default {
  '/v1': { target: process.env['SIEVEPOINT_URL'] ?? 'http://localhost:8080', secure: false },
};
