"""Reusable UI checks; run against the project retained by KEEP_TEST_PROJECT=1 pytest."""
import asyncio
import json
import os
from pathlib import Path

from playwright.async_api import async_playwright


async def main():
    base = os.environ['REACT_APP_BACKEND_URL'].rstrip('/')
    state = json.loads(Path('/tmp/transition_title_review.json').read_text())
    async with async_playwright() as p:
        browser = await p.chromium.launch(headless=True, args=['--no-sandbox'])
        page = await browser.new_page(viewport={'width': 1920, 'height': 1080})
        try:
            await page.goto(base)
            await page.evaluate('(t)=>localStorage.setItem("avc_token",t)', state['token'])
            await page.goto(base + '/projects/' + state['pid'])
            await page.get_by_test_id('preview-video').wait_for()
            print('PASS editor loads')
            for position, ms in [('top', 500), ('center', 1300), ('bottom', 2100), ('lower-third', 4600)]:
                await page.get_by_test_id('preview-seek-bar').evaluate('''(e,v)=>{
                  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(e,v);
                  e.dispatchEvent(new Event('input',{bubbles:true}));}''', str(ms))
                await page.wait_for_timeout(350)
                layer = page.get_by_test_id('preview-text-overlay')
                assert await layer.count() == 1
                print('PASS title', position, await layer.evaluate('(e)=>({text:e.textContent,font:getComputedStyle(e).fontFamily,color:getComputedStyle(e).color})'))
            await page.get_by_test_id('preview-seek-bar').evaluate('''(e)=>{
              Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(e,'3500');
              e.dispatchEvent(new Event('input',{bubbles:true}));}''')
            await page.wait_for_timeout(400)
            backdrop = page.get_by_test_id('preview-dissolve-backdrop')
            assert await backdrop.count() == 1
            assert await backdrop.evaluate('(e)=>e.paused && e.readyState>=2')
            print('PASS held dissolve backdrop')
            await page.get_by_test_id('preview-start-button').click(force=True)
            await page.get_by_test_id('preview-play-button').click(force=True)
            await page.wait_for_timeout(7000)
            assert await page.get_by_test_id('preview-timecode').text_content() == '00:00:06:00'
            assert await page.get_by_test_id('preview-play-button').get_attribute('data-playing') == 'false'
            print('PASS one-play boundary and end hold')
            error_text = await page.evaluate('''() => {
                const errorElements = Array.from(document.querySelectorAll('.error, [class*="error"], [id*="error"]'));
                return errorElements.map(el => el.textContent).join(', ');
            }''')
            print('Found error message: ' + error_text if error_text else 'No error messages found on the page')
        except Exception as exc:
            print('FAIL UI regression', exc)
            raise
        finally:
            await browser.close()


if __name__ == '__main__':
    asyncio.run(main())