const assert = require('node:assert/strict');
const {test} = require('node:test');
const {dateAt, countThrough, zonedDate} = require('../lib/recurring/schedule');

test('monthly dates preserve original anchor, weekly dates cross year and zones', () => {
  assert.equal(dateAt('2024-01-31', 'MONTHLY', 1), '2024-02-29');
  assert.equal(dateAt('2024-01-31', 'MONTHLY', 2), '2024-03-31');
  assert.equal(countThrough('2024-01-31', 'MONTHLY', '2024-03-30'), 2);
  assert.equal(dateAt('2026-12-30', 'WEEKLY', 1), '2027-01-06');
  assert.equal(zonedDate(new Date('2026-03-09T01:00:00Z'), 'America/Los_Angeles'), '2026-03-08');
});

test('calendar calculations agree with shared Android recurrence fixtures', () => {
  const fixtures = require('../../contracts/v1/recurring-fixtures.json');
  for (const {anchorDate,frequency,dates} of fixtures.dateCases) {
    assert.equal(countThrough(anchorDate,frequency,'0001-01-01'),0);
    dates.forEach((expected,index) => {
      assert.equal(dateAt(anchorDate,frequency,index),expected);
      assert.equal(countThrough(anchorDate,frequency,expected),index+1);
    });
  }
  for (const {instant,timeZone,today} of fixtures.todayCases) assert.equal(zonedDate(new Date(instant),timeZone),today);
});
