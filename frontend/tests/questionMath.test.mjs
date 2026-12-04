import assert from 'node:assert/strict'
import test from 'node:test'
import { optionDisplayText, splitQuestionMath } from '../src/utils/questionMath.ts'

test('renders the radicals in the sample question without consuming commas or prose', () => {
  const parts = splitQuestionMath('在实数 0，√9，2，√2 中')
  assert.deepEqual(parts.map(part => part.text), ['在实数 0，', undefined, '，2，', undefined, ' 中'])
  assert.match(parts[1].html, /<msqrt><mn>9<\/mn><\/msqrt>/)
  assert.match(parts[3].html, /<msqrt><mn>2<\/mn><\/msqrt>/)
})

test('renders grouped radicals, explicit fractions, scripts and display math', () => {
  const [radical, , fraction, , block] = splitQuestionMath(
    String.raw`√(x+1) 和 \frac{1}{\sqrt{2}}，\[\frac{x_1^2}{3}\]`,
  )
  assert.match(radical.html, /<msqrt>/)
  assert.match(fraction.html, /<mfrac>.*<msqrt>/)
  assert.match(block.html, /<msubsup>/)
  assert.equal(block.display, true)
})

test('leaves ordinary text, malformed math and unsupported commands as text', () => {
  for (const text of ['价格从 $5 到 $10', '1/2 < 2 & x²\n下一行', String.raw`\sqrt{2`, String.raw`$\notacommand{2}$`]) {
    assert.deepEqual(splitQuestionMath(text), [{ text }])
  }
  const [text, formula] = splitQuestionMath(String.raw`<img src="x">$x \href{javascript:alert(1)}{2}$`)
  assert.equal(text.text, '<img src="x">')
  assert.doesNotMatch(formula.html ?? '', /<a(?:\s|>)/)
})

test('only strips the matching choice prefix for presentation', () => {
  assert.equal(optionDisplayText('A. √9', 0), '√9')
  assert.equal(optionDisplayText('B．√2', 1), '√2')
  assert.equal(optionDisplayText('B. √2', 0), 'B. √2')
  assert.equal(optionDisplayText('AB = 2', 0), 'AB = 2')
})
