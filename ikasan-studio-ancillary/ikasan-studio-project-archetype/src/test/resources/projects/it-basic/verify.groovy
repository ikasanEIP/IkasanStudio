// Check the generated checkout, since the archetype archiver can exclude dotfiles.
def checkout = new File(basedir, 'project/basic-project')
def settings = new File(checkout, 'ikasan-studio.properties')
assert settings.isFile()
def lines = settings.readLines('UTF-8')
['formatVersion=2', 'module=basic-project', 'ownership=studio', 'applicationRoot=.'].each { setting ->
    int index = lines.indexOf(setting)
    assert index > 0
    assert lines[index - 1].startsWith('# ')
}
assert !new File(checkout, '.ikasan-studio-project').exists()
assert !new File(checkout, '.ikasan-studio/layout.properties').exists()
def ignore = new File(checkout, '.gitignore').readLines('UTF-8')
assert ignore.containsAll(['/.ikasan-studio/', '!/ikasan-studio.properties', '!/ikasan-studio-flow-owners.json'])
return true
